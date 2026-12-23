// Golf putt sensor on an M5StickC PLUS2 strapped to the putter grip.
//
// The MPU6886 is read at 400 Hz by its own task; putt.h (the watch's detector, ported) finds each
// putt. The screen shows face, path and tempo; every putt is stored in flash with its head trace
// and sent over Bluetooth LE (Nordic UART service) to the phone app, which can also ask for the
// stored ones. It always measures. Buttons: M5 (front) numbers / trace; side button opens the
// menu (calibrate the path, right / left-handed, new session, switch off), where the side button
// moves and M5 chooses. The bottom line always says what the buttons do.
#include <M5Unified.h>
#include <NimBLEDevice.h>
#include <LittleFS.h>
#include <Preferences.h>
#include <esp_timer.h>
#include <mutex>
#include "putt.h"
#include "swing.h"

static const char* FW = "0.7";

// ---------- IMU (MPU6886 on the internal I2C bus) ----------
static const uint8_t MPU = 0x68;
static const uint32_t I2C_HZ = 400000;
// Putt: ±8 g, ±500 °/s (fine). Swing: ±16 g, ±2000 °/s (a full swing turns the grip ~2000 °/s).
static double ACC_SCALE = 9.80665 / 4096.0;
static double GYR_SCALE = (M_PI / 180.0) / 65.5;
static const int RATE_HZ = 400;

static void imuSetup(bool swingRange = false) {
    auto& i2c = M5.In_I2C;
    i2c.writeRegister8(MPU, 0x6B, 0x01, I2C_HZ);  // wake, PLL clock
    delay(20);
    i2c.writeRegister8(MPU, 0x19, 0x00, I2C_HZ);  // sample rate 1 kHz
    i2c.writeRegister8(MPU, 0x1A, 0x01, I2C_HZ);  // gyro low-pass 176 Hz
    i2c.writeRegister8(MPU, 0x1B, swingRange ? 0x18 : 0x08, I2C_HZ);  // gyro ±2000 / ±500 °/s
    i2c.writeRegister8(MPU, 0x1C, swingRange ? 0x18 : 0x10, I2C_HZ);  // accel ±16 / ±8 g
    ACC_SCALE = 9.80665 / (swingRange ? 2048.0 : 4096.0);
    GYR_SCALE = (M_PI / 180.0) / (swingRange ? 16.4 : 65.5);
    i2c.writeRegister8(MPU, 0x1D, 0x01, I2C_HZ);  // accel low-pass 218 Hz (keeps the ball's shock)
    i2c.writeRegister8(MPU, 0x23, 0x00, I2C_HZ);  // no FIFO
}

static std::mutex i2cMtx;  // the IMU task and the clock (RTC) share the bus

static bool imuRead(double a[3], double g[3]) {
    uint8_t b[14];
    std::lock_guard<std::mutex> l(i2cMtx);
    if (!M5.In_I2C.readRegister(MPU, 0x3B, b, 14, I2C_HZ)) return false;
    auto s16 = [&](int i) { return (int16_t)((b[i] << 8) | b[i + 1]); };
    for (int k = 0; k < 3; k++) { a[k] = s16(2 * k) * ACC_SCALE; g[k] = s16(8 + 2 * k) * GYR_SCALE; }
    return true;
}

// ---------- state shared between the sensor task and the UI loop ----------
struct Item { putt::Putt p; std::string line; };
static std::mutex mtx;
static std::deque<Item> outbox;          // putts to store, show and send
static std::deque<std::string> rejects;  // reasons, for the screen
static volatile putt::State detState = putt::State::WAIT_STILL;
static volatile bool wantReset = false;
/** Paused from the menu: the sensor is not read for putts and nothing beeps. */
static volatile bool paused = false;
static bool sound = true;
static void beep(int hz, int ms) { if (sound) M5.Speaker.tone(hz, ms); }
static putt::Detector det;
// Swing mode (driving range in the TV): the game asks for it with MODE SWING or CLUB <id> <len>.
static swing::Detector sw;
static volatile bool swingMode = false, wantMode = false;
static volatile swing::State swState = swing::State::WAIT_STILL;
static std::deque<swing::Swing> swingbox;
static std::string clubId = "7i";
static bool haveSwing = false; static swing::Swing lastSwing;
static double gyrOffset[3] = { 0, 0, 0 };
static Preferences prefs;

// clock: epoch ms = bootEpoch + millis(); from the RTC, set by the phone
static int64_t bootEpoch = 0;
static int64_t nowMs() { return bootEpoch + (int64_t)millis(); }

static int64_t daysFromCivil(int y, unsigned m, unsigned d) {
    y -= m <= 2;
    const int era = (y >= 0 ? y : y - 399) / 400;
    const unsigned yoe = (unsigned)(y - era * 400);
    const unsigned doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
    const unsigned doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    return era * 146097 + (int64_t)doe - 719468;
}

static void clockFromRtc() {
    auto dt = M5.Rtc.getDateTime();
    if (dt.date.year < 2024) return;
    int64_t s = daysFromCivil(dt.date.year, dt.date.month, dt.date.date) * 86400LL + dt.time.hours * 3600 + dt.time.minutes * 60 + dt.time.seconds;
    bootEpoch = s * 1000 - (int64_t)millis();
}

static void clockSet(int64_t epochMs) {
    bootEpoch = epochMs - (int64_t)millis();
    time_t s = (time_t)(epochMs / 1000);
    struct tm t; gmtime_r(&s, &t);
    std::lock_guard<std::mutex> l(i2cMtx);
    M5.Rtc.setDateTime(&t);
}

// ---------- sensor task ----------
static TaskHandle_t sensorTask = nullptr;
static void IRAM_ATTR onTick(void*) {
    BaseType_t woke = pdFALSE;
    vTaskNotifyGiveFromISR(sensorTask, &woke);
    if (woke) portYIELD_FROM_ISR();
}

static void sensorLoop(void*) {
    bool pendingTrace = false; double traceAt = 0; putt::Putt pending;
    det.onState = [](putt::State s) { detState = s; };
    det.onPutt = [&](const putt::Putt& p) {
        pending = p; pending.ts = nowMs(); pendingTrace = true; traceAt = esp_timer_get_time() / 1e6 + putt::Detector::TRACE_AFTER + 0.05;
    };
    det.onReject = [](const char* why, const putt::Putt&) { std::lock_guard<std::mutex> l(mtx); rejects.push_back(why); };
    sw.onState = [](swing::State s) { swState = s; };
    sw.onSwing = [](const swing::Swing& s) { swing::Swing x = s; x.ts = nowMs(); std::lock_guard<std::mutex> l(mtx); swingbox.push_back(x); };
    sw.onReject = [](const char* why) { std::lock_guard<std::mutex> l(mtx); rejects.push_back(why); };
    double a[3], g[3];
    for (;;) {
        ulTaskNotifyTake(pdTRUE, portMAX_DELAY);
        if (wantMode) { { std::lock_guard<std::mutex> l(i2cMtx); imuSetup(swingMode); } det.reset(); sw.reset(); pendingTrace = false; wantMode = false; }
        if (wantReset) { det.reset(); sw.reset(); pendingTrace = false; wantReset = false; }
        if (paused) continue;
        if (!imuRead(a, g)) continue;
        double t = esp_timer_get_time() / 1e6;
        if (swingMode) {
            sw.feedAccel(a[0], a[1], a[2]);
            sw.feedGyro(t, g[0] - gyrOffset[0], g[1] - gyrOffset[1], g[2] - gyrOffset[2]);
            continue;
        }
        det.feedAccel(a[0], a[1], a[2]);
        det.feedGyro(t, g[0] - gyrOffset[0], g[1] - gyrOffset[1], g[2] - gyrOffset[2]);
        if (pendingTrace && t >= traceAt) {
            pendingTrace = false;
            putt::Trace tr;
            std::string line = "PUTT " + putt::encode(pending) + "#" + (det.trace(tr) ? tr.encode() : std::string());
            std::lock_guard<std::mutex> l(mtx);
            outbox.push_back({ pending, line });
        }
    }
}

/** Zero-rate offset of this gyro (the MPU6886 can be several °/s off): measured lying still at boot. */
static void gyroOffsetAtBoot() {
    gyrOffset[0] = prefs.getDouble("g0", 0); gyrOffset[1] = prefs.getDouble("g1", 0); gyrOffset[2] = prefs.getDouble("g2", 0);
    double s[3] = { 0, 0, 0 }, s2[3] = { 0, 0, 0 }, a[3], g[3]; int n = 0;
    for (int i = 0; i < 200; i++) {
        if (imuRead(a, g)) { for (int k = 0; k < 3; k++) { s[k] += g[k]; s2[k] += g[k] * g[k]; } n++; }
        delay(5);
    }
    if (n < 150) return;
    for (int k = 0; k < 3; k++) { double m = s[k] / n, sd = sqrt(std::max(0.0, s2[k] / n - m * m)); if (sd > 0.01) return; }  // moving: keep the saved one
    for (int k = 0; k < 3; k++) gyrOffset[k] = s[k] / n;
    prefs.putDouble("g0", gyrOffset[0]); prefs.putDouble("g1", gyrOffset[1]); prefs.putDouble("g2", gyrOffset[2]);
}

// ---------- storage: one line per putt in /putts.txt ----------
static const char* STORE = "/putts.txt";
static void storeLine(const std::string& line) {
    File f = LittleFS.open(STORE, FILE_APPEND);
    if (!f) return;
    f.print(line.c_str()); f.print('\n');
    size_t sz = f.size(); f.close();
    if (sz > 1500000) { LittleFS.remove("/putts.old"); LittleFS.rename(STORE, "/putts.old"); }
}

// ---------- Bluetooth LE: Nordic UART service, text lines ----------
static NimBLEUUID SVC("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
static NimBLEUUID RX_UUID("6E400002-B5A3-F393-E0A9-E50E24DCCA9E");   // phone → stick
static NimBLEUUID TX_UUID("6E400003-B5A3-F393-E0A9-E50E24DCCA9E");   // stick → phone
static NimBLECharacteristic* txChar = nullptr;
static volatile bool connected = false;
static std::string rxBuf;
static std::deque<std::string> commands;
static volatile uint16_t mtu = 23;

static void sendLine(const std::string& s) {
    if (!connected || !txChar) return;
    std::string m = s + "\n";
    size_t chunk = std::max<int>(20, (int)mtu - 3);
    for (size_t i = 0; i < m.size() && connected; i += chunk) {
        txChar->setValue((const uint8_t*)m.data() + i, std::min(chunk, m.size() - i));
        txChar->notify();
        delay(6);  // let the stack keep up
    }
}

class ServerCb : public NimBLEServerCallbacks {
    void onConnect(NimBLEServer*, ble_gap_conn_desc*) override { connected = true; }
    void onDisconnect(NimBLEServer*) override { connected = false; mtu = 23; NimBLEDevice::startAdvertising(); }
    void onMTUChange(uint16_t m, ble_gap_conn_desc*) override { mtu = m; }
};
class RxCb : public NimBLECharacteristicCallbacks {
    void onWrite(NimBLECharacteristic* c) override {
        std::lock_guard<std::mutex> l(mtx);
        rxBuf += c->getValue();
        size_t nl;
        while ((nl = rxBuf.find('\n')) != std::string::npos) { commands.push_back(rxBuf.substr(0, nl)); rxBuf.erase(0, nl + 1); }
    }
};

static void bleSetup() {
    NimBLEDevice::init("Golf Putt M5");
    NimBLEDevice::setMTU(247);
    NimBLEDevice::setPower(ESP_PWR_LVL_P9);
    NimBLEServer* srv = NimBLEDevice::createServer();
    srv->setCallbacks(new ServerCb());
    NimBLEService* svc = srv->createService(SVC);
    txChar = svc->createCharacteristic(TX_UUID, NIMBLE_PROPERTY::NOTIFY);
    svc->createCharacteristic(RX_UUID, NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR)->setCallbacks(new RxCb());
    svc->start();
    NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
    adv->addServiceUUID(SVC);
    adv->setScanResponse(true);
    adv->start();
}

// ---------- calibration of the path (5 straight putts) ----------
static const int CALIB_PUTTS = 5;
static const double CALIB_MAX_SPREAD = 4.0;
static int calibrating = -1;  // -1: no; else putts taken
static std::vector<double> calibRaw;
static std::string calibMsg;
static uint32_t calibDoneAt = 0; static bool calibOk = false;  // result screen after the 5th putt

/** Why the stick last started: shown for a while if it was not a normal power-on (a crash, low battery). */
static const char* bootWhy = nullptr;
static const char* resetName(esp_reset_reason_t r) {
    switch (r) {
        case ESP_RST_PANIC: return "error";
        case ESP_RST_INT_WDT: case ESP_RST_TASK_WDT: case ESP_RST_WDT: return "trabado";
        case ESP_RST_BROWNOUT: return "bateria baja";
        default: return nullptr;
    }
}

static std::string info() {
    char b[176];
    snprintf(b, sizeof b, "INFO fw=%s bat=%d lefty=%d path=%s heap=%u reset=%s mode=%s club=%s", FW, (int)M5.Power.getBatteryLevel(), det.leftHanded ? 1 : 0,
             std::isnan(det.pathOffset) ? "no" : "si", (unsigned)ESP.getFreeHeap(), bootWhy ? bootWhy : "ok", swingMode ? "swing" : "putt", clubId.c_str());
    return b;
}

static void setMode(bool swingOn) {
    if (swingOn == swingMode) { sendLine(info()); return; }
    swingMode = swingOn; wantMode = true; haveSwing = false;
    beep(swingOn ? 2600 : 1800, 60);
    sendLine(info());
}

static void handleCommand(const std::string& c) {
    if (c.rfind("TIME ", 0) == 0) clockSet(atoll(c.c_str() + 5));
    else if (c.rfind("LEFTY ", 0) == 0) { det.leftHanded = c.size() > 6 && c[6] == '1'; sw.leftHanded = det.leftHanded; prefs.putBool("lefty", det.leftHanded); sendLine(info()); }
    else if (c == "MODE SWING" || c == "MODE PUTT") setMode(c == "MODE SWING");
    else if (c.rfind("CLUB ", 0) == 0) {   // CLUB <id> <length m>: the range chose a club
        char id[8] = { 0 }; double len = 0;
        if (sscanf(c.c_str() + 5, "%7s %lf", id, &len) == 2 && len > 0.5 && len < 1.4) { clubId = id; sw.clubLen = len; }
        setMode(true);
    }
    else if (c.rfind("SYNC ", 0) == 0) {
        long long after = atoll(c.c_str() + 5);
        sendLine(info());
        for (const char* path : { "/putts.old", STORE }) {
            File f = LittleFS.open(path, FILE_READ);
            if (!f) continue;
            while (f.available() && connected) {
                String l = f.readStringUntil('\n');
                // "PUTT face,tempo,speed,back,backMs,downMs,ts,..." : the 7th field is the time
                int comma = 0, i = 5;
                while (comma < 6 && i < (int)l.length()) if (l[i++] == ',') comma++;
                if (atoll(l.c_str() + i) > after) sendLine(l.c_str());
            }
            f.close();
        }
        sendLine("END");
    } else if (c == "INFO") sendLine(info());
}

// ---------- screen (240 x 135, landscape) ----------
static M5Canvas canvas(&M5.Display);
static const uint16_t BG = 0x0000, C_WHITE = 0xFFFF, GREY = 0x8410, C_GREEN = 0x2E8B, AMBER = 0xFD20, C_RED = 0xF8A2, C_BLUE = 0x3D5F, DIM = 0x2104;
static bool haveLast = false; static putt::Putt last; static putt::Trace lastTrace; static int count = 0;
static int view = 0;  // 0 numbers, 1 trace
static std::string lastReject; static uint32_t rejectAt = 0;

static uint16_t valueColour(double f) { f = fabs(f); return f <= 1.0 ? C_GREEN : f <= 2.5 ? AMBER : C_RED; }
static const char* faceWord(double f) { return fabs(f) < 0.5 ? "recta" : f > 0 ? "cerrada" : "abierta"; }
static const char* pathWord(double p) { return fabs(p) < 0.5 ? "recto" : p > 0 ? "fuera-dentro" : "dentro-fuera"; }

static void parseTrace(const std::string& line, putt::Trace& tr) {
    tr = putt::Trace();
    size_t h = line.find('#'); if (h == std::string::npos) return;
    std::string s = line.substr(h + 1);
    size_t p1 = s.find('|'); if (p1 == std::string::npos) return;
    size_t p2 = s.find('|', p1 + 1); if (p2 == std::string::npos) return;
    tr.top = atoi(s.c_str()); tr.impact = atoi(s.c_str() + p1 + 1);
    char* q = (char*)s.c_str() + p2 + 1;
    while (*q && *q != '|') {
        float a = strtof(q, &q); if (*q == ',') q++;
        float sd = strtof(q, &q); if (*q == ';') q++;
        tr.along.push_back(a / 1000); tr.side.push_back(sd / 1000);
    }
    tr.leftHanded = det.leftHanded;
}

static void drawStatus() {
    canvas.setTextDatum(top_left); canvas.setFont(&fonts::Font2);
    const char* st; uint16_t col;
    if (paused) { st = "En pausa"; col = GREY; }
    else if (swingMode) switch (swState) {
        case swing::State::ARMED: st = "Swing: Listo"; col = C_GREEN; break;
        case swing::State::SWING: st = "Swing..."; col = AMBER; break;
        default: st = "Swing: quieta en el address..."; col = GREY;
    }
    else switch (detState) {
        case putt::State::ARMED: st = calibrating >= 0 ? "Calibrando: Listo" : "Listo"; col = C_GREEN; break;
        case putt::State::BACKSWING: case putt::State::DOWNSWING: st = "Golpe..."; col = AMBER; break;
        default: st = calibrating >= 0 ? "Calibrando: quieta..." : "Quieta en el address..."; col = GREY;
    }
    canvas.fillCircle(8, 9, 4, col);
    canvas.setTextColor(col); canvas.drawString(st, 17, 1);
    char b[40]; snprintf(b, sizeof b, "%s%d%%", connected ? "BT " : "", (int)M5.Power.getBatteryLevel());
    canvas.setTextDatum(top_right); canvas.setTextColor(connected ? C_BLUE : GREY); canvas.drawString(b, 238, 1);
}

static void drawSwing() {
    char b[64];
    canvas.setTextDatum(middle_center);
    if (!haveSwing) {
        canvas.setFont(&fonts::Font2); canvas.setTextColor(C_WHITE);
        snprintf(b, sizeof b, "Modo swing - palo %s", clubId.c_str()); canvas.drawString(b, 120, 46);
        canvas.drawString("Quieta en el address y swing", 120, 68);
        canvas.setTextColor(GREY); canvas.drawString("los datos van a la tele", 120, 92);
        return;
    }
    const swing::Swing& s = lastSwing;
    canvas.setTextDatum(top_center); canvas.setFont(&fonts::Font2); canvas.setTextColor(GREY);
    canvas.drawString("CABEZA km/h", 62, 22); canvas.drawString("CARA", 150, 22); canvas.drawString("PATH", 207, 22);
    canvas.setFont(&fonts::FreeSansBold18pt7b); canvas.setTextColor(s.saturated ? AMBER : C_WHITE);
    snprintf(b, sizeof b, "%.0f", s.speed * 3.6); canvas.drawString(b, 62, 40);
    canvas.setFont(&fonts::FreeSansBold12pt7b);
    snprintf(b, sizeof b, "%+.1f", s.faceDeg); canvas.setTextColor(valueColour(s.faceDeg / 1.5)); canvas.drawString(b, 150, 44);
    snprintf(b, sizeof b, "%+.1f", s.pathDeg); canvas.setTextColor(valueColour(s.pathDeg / 2)); canvas.drawString(b, 207, 44);
    canvas.setFont(&fonts::Font2); canvas.setTextColor(C_WHITE);
    canvas.drawString(faceWord(s.faceDeg), 150, 74); canvas.drawString(fabs(s.pathDeg) < 0.5 ? "recto" : s.pathDeg > 0 ? "fuera-dentro" : "dentro-fuera", 207, 74);
    canvas.drawFastVLine(120, 26, 66, DIM);
    snprintf(b, sizeof b, "Tempo %.1f:1   ataque %+.1f   %s", s.tempo, s.attackDeg, clubId.c_str());
    canvas.setTextDatum(middle_center); canvas.drawString(b, 120, 104);
}

static void drawNumbers() {
    char b[48];
    canvas.setTextDatum(middle_center);
    if (paused) {
        canvas.setFont(&fonts::FreeSansBold18pt7b); canvas.setTextColor(GREY); canvas.drawString("En pausa", 120, 55);
        canvas.setFont(&fonts::Font2); canvas.drawString("2 toques en M5 para seguir", 120, 88);
        return;
    }
    if (swingMode) { drawSwing(); return; }
    if (calibDoneAt && millis() - calibDoneAt < 5000) {   // the result of the calibration, big
        canvas.setFont(&fonts::FreeSansBold12pt7b); canvas.setTextColor(calibOk ? C_GREEN : AMBER);
        canvas.drawString(calibOk ? "Path calibrado" : "No se calibro", 120, 52);
        canvas.setFont(&fonts::Font2); canvas.setTextColor(C_WHITE); canvas.drawString(calibMsg.c_str(), 120, 84);
        return;
    }
    if (calibrating >= 0) {
        canvas.setTextColor(C_WHITE); canvas.setFont(&fonts::FreeSansBold18pt7b);
        canvas.setFont(&fonts::Font2); canvas.setTextColor(C_BLUE); canvas.drawString("CALIBRAR PATH", 120, 30);
        canvas.setTextColor(C_WHITE); canvas.setFont(&fonts::FreeSansBold18pt7b);
        snprintf(b, sizeof b, "%d / %d", calibrating, CALIB_PUTTS); canvas.drawString(b, 120, 58);
        canvas.setFont(&fonts::Font2); canvas.setTextColor(GREY);
        canvas.drawString("putts rectos siguiendo una linea", 120, 86);
        if (!calibMsg.empty()) { canvas.setTextColor(AMBER); canvas.drawString(calibMsg.c_str(), 120, 104); }
        return;
    }
    if (!haveLast) {
        canvas.setFont(&fonts::Font2); canvas.setTextColor(C_WHITE);
        canvas.drawString("Quedate quieta en el address", 120, 52);
        canvas.drawString("y patea cuando diga Listo", 120, 72);
        canvas.setTextColor(GREY); canvas.drawString(std::isnan(det.pathOffset) ? "Path sin calibrar (menu)" : "Path calibrado", 120, 98);
        return;
    }
    // face (left) and path (right)
    canvas.setTextDatum(top_center); canvas.setFont(&fonts::Font2); canvas.setTextColor(GREY);
    canvas.drawString("CARA", 62, 22); canvas.drawString("PATH", 180, 22);
    canvas.setFont(&fonts::FreeSansBold18pt7b);
    snprintf(b, sizeof b, "%+.1f", last.faceDeg); canvas.setTextColor(valueColour(last.faceDeg)); canvas.drawString(b, 62, 40);
    if (std::isnan(last.pathDeg)) { canvas.setFont(&fonts::Font2); canvas.setTextColor(GREY); canvas.drawString("sin calibrar", 180, 46); canvas.drawString("(mantene M5)", 180, 62); }
    else { snprintf(b, sizeof b, "%+.1f", last.pathDeg); canvas.setTextColor(valueColour(last.pathDeg)); canvas.drawString(b, 180, 40); }
    canvas.setFont(&fonts::Font2); canvas.setTextColor(C_WHITE);
    canvas.drawString(faceWord(last.faceDeg), 62, 78);
    if (!std::isnan(last.pathDeg)) canvas.drawString(pathWord(last.pathDeg), 180, 78);
    canvas.drawFastVLine(120, 26, 70, DIM);
    snprintf(b, sizeof b, "Tempo %.1f:1   %.0f grados   %.1f m/s", last.tempo, last.backDeg, last.speed);
    canvas.setTextColor(C_WHITE); canvas.drawString(b, 120, 96);
    snprintf(b, sizeof b, "#%d", count);
    canvas.setTextDatum(top_right); canvas.setTextColor(GREY); canvas.drawString(b, 237, 22);
}

/** The head seen from above as the golfer sees it: target to the left for a right-hander. */
static void drawTrace() {
    if (!haveLast || lastTrace.along.size() < 2) {
        canvas.setTextDatum(middle_center); canvas.setFont(&fonts::Font2); canvas.setTextColor(GREY); canvas.drawString("Sin recorrido", 120, 70); return;
    }
    const float x0 = 120, y0 = 66, sx = 300, sy = 600;  // px per m: 30 cm = 90 px; side zoomed ×2
    int dir = det.leftHanded ? 1 : -1;
    for (int cm = -30; cm <= 30; cm += 10) canvas.drawFastVLine(x0 + dir * cm / 100.0f * sx, 22, 92, cm == 0 ? 0x4208 : DIM);
    canvas.drawFastHLine(10, y0, 220, DIM);
    uint16_t through = std::isnan(last.pathDeg) ? C_WHITE : valueColour(last.pathDeg);
    for (size_t i = 1; i < lastTrace.along.size(); i++) {
        float xa = x0 + dir * lastTrace.along[i - 1] * sx, ya = y0 + lastTrace.side[i - 1] * sy;
        float xb = x0 + dir * lastTrace.along[i] * sx, yb = y0 + lastTrace.side[i] * sy;
        uint16_t col = (int)i <= lastTrace.top ? GREY : through;
        canvas.drawLine(xa, ya, xb, yb, col); canvas.drawLine(xa, ya + 1, xb, yb + 1, col);
    }
    if (lastTrace.impact >= 0 && lastTrace.impact < (int)lastTrace.along.size())
        canvas.fillCircle(x0 + dir * lastTrace.along[lastTrace.impact] * sx, y0 + lastTrace.side[lastTrace.impact] * sy, 3, C_WHITE);
    canvas.setTextDatum(bottom_left); canvas.setFont(&fonts::Font2); canvas.setTextColor(GREY);
    canvas.drawString(det.leftHanded ? "objetivo ->" : "<- objetivo", det.leftHanded ? 160 : 6, 114);
}

// ---------- menu (side button moves, M5 chooses) ----------
enum MenuItem { M_BACK, M_PAUSE, M_MODE, M_VIEW, M_CALIB, M_HAND, M_SOUND, M_NEW, M_OFF, M_COUNT };
static bool menuOpen = false; static int menuSel = 0; static uint32_t menuAt = 0;

static std::string menuLabel(int i) {
    switch (i) {
        case M_BACK: return "Volver";
        case M_PAUSE: return paused ? "Seguir midiendo" : "Pausar";
        case M_MODE: return swingMode ? "Modo: swing (pasar a putt)" : "Modo: putt (pasar a swing)";
        case M_VIEW: return view == 0 ? "Ver recorrido" : "Ver numeros";
        case M_SOUND: return sound ? "Sonido: si" : "Sonido: no";
        case M_CALIB: return calibrating >= 0 ? "Cancelar calibracion" : std::isnan(det.pathOffset) ? "Calibrar path (sin calibrar)" : "Recalibrar path (ya calibrado)";
        case M_HAND: return det.leftHanded ? "Golfista: zurda" : "Golfista: diestra";
        case M_NEW: return "Nueva sesion (contador a 0)";
        default: return "Apagar";
    }
}

static void drawMenu() {
    canvas.setFont(&fonts::Font2); canvas.setTextDatum(middle_left);
    // five rows fit above the hint bar: the list scrolls with the selection
    const int rows = 5;
    int first = std::max(0, std::min(menuSel - 2, (int)M_COUNT - rows));
    for (int i = first; i < std::min((int)M_COUNT, first + rows); i++) {
        int y = 30 + (i - first) * 19;
        if (i == menuSel) { canvas.fillRoundRect(8, y - 9, 224, 18, 5, C_BLUE); canvas.setTextColor(C_WHITE); }
        else canvas.setTextColor(GREY);
        canvas.drawString(menuLabel(i).c_str(), 16, y);
    }
}

static void startCalibration() {
    calibrating = 0; calibRaw.clear(); calibMsg.clear(); wantReset = true; view = 0;
    beep(3000, 60);
}

static void choose(int i) {
    menuOpen = false;
    switch (i) {
        case M_PAUSE: paused = !paused; if (!paused) wantReset = true; break;
        case M_SOUND: sound = !sound; prefs.putBool("sound", sound); menuOpen = true; menuAt = millis(); break;
        case M_MODE: setMode(!swingMode); break;
        case M_VIEW: view = 1 - view; break;
        case M_CALIB:
            if (calibrating >= 0) { calibrating = -1; calibMsg = "calibracion cancelada"; calibOk = false; calibDoneAt = millis(); }
            else { paused = false; startCalibration(); }
            break;
        case M_HAND: det.leftHanded = !det.leftHanded; prefs.putBool("lefty", det.leftHanded); menuOpen = true; menuAt = millis(); break;
        case M_NEW: count = 0; haveLast = false; calibMsg.clear(); break;
        case M_OFF: M5.Display.fillScreen(BG); delay(100); M5.Power.powerOff(); break;
        default: break;
    }
}

/** Bottom line: what the buttons do now (or why the last movement did not count). */
static void drawHint() {
    canvas.fillRect(0, 119, 240, 16, DIM);
    canvas.setTextDatum(middle_center); canvas.setFont(&fonts::Font2);
    if (bootWhy && millis() < 20000 && !menuOpen) {
        canvas.setTextColor(AMBER); canvas.drawString((std::string("Se reinicio (") + bootWhy + ")").c_str(), 120, 127); return;
    }
    if (!lastReject.empty() && millis() - rejectAt < 6000 && !menuOpen) {
        canvas.setTextColor(AMBER); canvas.drawString(("No conto: " + lastReject).c_str(), 120, 127); return;
    }
    canvas.setTextColor(0xC618);
    const char* h = menuOpen ? "Lado: bajar     M5: elegir"
        : paused ? "M5 2 toques: seguir   Lado: menu"
        : calibrating >= 0 ? "M5 1: pausa  2: seguir  Lado: menu"
        : "M5 1: pausa  2: de nuevo  Lado: menu";
    canvas.drawString(h, 120, 127);
}

static void draw() {
    canvas.fillSprite(BG);
    if (menuOpen) { canvas.setTextDatum(top_left); canvas.setFont(&fonts::Font2); canvas.setTextColor(C_WHITE); canvas.drawString("Menu", 8, 1); drawMenu(); }
    else {
        drawStatus();
        if (paused || view == 0 || calibrating >= 0 || swingMode) drawNumbers(); else drawTrace();
    }
    drawHint();
    canvas.pushSprite(0, 0);
}

// ---------- setup / loop ----------
void setup() {
    bootWhy = resetName(esp_reset_reason());
    auto cfg = M5.config();
    M5.begin(cfg);
    M5.Display.setRotation(1);
    M5.Display.setBrightness(110);
    canvas.setColorDepth(16);
    canvas.createSprite(240, 135);
    canvas.fillSprite(BG); canvas.setTextColor(C_WHITE); canvas.setTextDatum(middle_center); canvas.setFont(&fonts::Font2);
    canvas.drawString("Golf Putt", 120, 50); canvas.setTextColor(GREY); canvas.drawString("dejalo quieto un segundo...", 120, 75);
    canvas.pushSprite(0, 0);
    prefs.begin("putt", false);
    imuSetup();
    gyroOffsetAtBoot();
    det.leftHanded = prefs.getBool("lefty", false); sw.leftHanded = det.leftHanded;
    sound = prefs.getBool("sound", true);
    det.pathOffset = prefs.getDouble("pathOff", NAN);
    clockFromRtc();
    LittleFS.begin(true);
    bleSetup();
    xTaskCreatePinnedToCore(sensorLoop, "imu", 12288, nullptr, 5, &sensorTask, 1);
    esp_timer_create_args_t ta = {}; ta.callback = onTick; ta.name = "imu";
    esp_timer_handle_t tm; esp_timer_create(&ta, &tm); esp_timer_start_periodic(tm, 1000000 / RATE_HZ);
}

void loop() {
    M5.update();
    // buttons: M5 (front) = A, side = B. Presses, not holds: nothing happens by leaning on them.
    if (menuOpen && millis() - menuAt > 15000) menuOpen = false;
    if (M5.BtnB.wasPressed()) {
        if (menuOpen) menuSel = (menuSel + 1) % M_COUNT; else { menuOpen = true; menuSel = 0; }
        menuAt = millis();
    }
    // front button: in the menu it chooses at once; otherwise one tap pauses, two taps start measuring again
    static bool swallow = false;   // the press that chose in the menu is not also a tap
    if (M5.BtnA.wasPressed() && menuOpen) { choose(menuSel); swallow = true; }
    if (M5.BtnA.wasSingleClicked() || M5.BtnA.wasDoubleClicked()) {
        bool twice = M5.BtnA.wasDoubleClicked();
        if (swallow) swallow = false;
        else if (!menuOpen) {
            if (twice) { paused = false; wantReset = true; beep(2000, 40); delay(60); beep(2600, 40); }
            else if (!paused) { paused = true; beep(1200, 80); }
        }
    }

    std::deque<Item> got; std::deque<std::string> why, cmds; std::deque<swing::Swing> swings;
    { std::lock_guard<std::mutex> l(mtx); got.swap(outbox); why.swap(rejects); cmds.swap(commands); swings.swap(swingbox); }
    for (auto& s : swings) {   // not stored: the range keeps the session
        lastSwing = s; haveSwing = true; count++;
        beep(s.saturated ? 1500 : 2400, 50);
        sendLine("SWING " + swing::encode(s));
    }
    for (auto& c : cmds) handleCommand(c);
    for (auto& w : why) { lastReject = w; rejectAt = millis(); beep(700, 120); }
    for (auto& it : got) {
        if (calibrating >= 0) {
            if (!std::isnan(it.p.pathRaw)) calibRaw.push_back(it.p.pathRaw);
            calibrating = (int)calibRaw.size();
            beep(2500, 40);
            if (calibrating >= CALIB_PUTTS) {
                double mean, sd; putt::pathCalibration(calibRaw, mean, sd);
                char b[48];
                if (sd <= CALIB_MAX_SPREAD) {
                    det.pathOffset = mean; prefs.putDouble("pathOff", mean);
                    snprintf(b, sizeof b, "dispersion +-%.1f grados", sd); calibMsg = b; calibrating = -1;
                    calibOk = true; calibDoneAt = millis(); view = 0;
                    beep(3500, 150);
                } else {
                    snprintf(b, sizeof b, "Muy disperso (+-%.1f): 5 mas", sd); calibMsg = b;
                    calibRaw.clear(); calibrating = 0;
                    calibOk = false; calibDoneAt = millis(); beep(500, 400);
                }
            }
            continue;
        }
        count++; last = it.p; haveLast = true; parseTrace(it.line, lastTrace);
        storeLine(it.line);
        sendLine(it.line);
    }
    static uint32_t lastDraw = 0;
    if (millis() - lastDraw > 66) { lastDraw = millis(); draw(); }
    delay(5);
}
