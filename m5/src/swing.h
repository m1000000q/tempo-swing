// Full-swing detector for the M5 on the butt of the grip (CT10-style mount: the stick lies flat on
// the end of the grip, so the shaft is the sensor's Z axis). Pure C++ (no Arduino), tested on a PC
// with simulated swings (test/native/sim_swings.cpp).
//
//  - Still at address: gravity gives "up" and the shaft's direction; the target line is the
//    horizontal perpendicular to the shaft (its side is taken from the downswing's direction).
//  - Moving: the gyro is integrated (quaternions) from the address orientation.
//  - Top: where the rotation about the backswing's main axis reverses.
//  - Impact: the shaft back at its address angle, near the peak speed (or the peak speed).
//  - At impact: head speed = rotation speed × club length; face = where the face (square at
//    address) points, seen from above; path and attack = direction of the head's velocity.
// The accelerometer saturates in a full swing, so it is used only when still.
// Units: time s, accelerometer m/s², gyro rad/s.
#pragma once
#include "putt.h"   // Q, V, quaternion helpers

namespace swing {
using putt::Q; using putt::V;

struct Swing {
    double speed = 0;      // head speed, m/s
    double faceDeg = 0;    // + closed (left for a right-hander)
    double pathDeg = 0;    // + out-to-in (left for a right-hander)
    double attackDeg = 0;  // + up
    double tempo = 0;      // backswing time / downswing time
    int backMs = 0, downMs = 0;
    double topDeg = 0;     // how far the shaft turned back, deg
    bool saturated = false;
    long long ts = 0;
};

/** "SWING speed,face,path,attack,tempo,backMs,downMs,ts,sat" without the word. */
inline std::string encode(const Swing& s) {
    char b[160];
    snprintf(b, sizeof b, "%.2f,%.2f,%.2f,%.2f,%.2f,%d,%d,%lld,%d", s.speed, s.faceDeg, s.pathDeg, s.attackDeg, s.tempo,
             s.backMs, s.downMs, s.ts, s.saturated ? 1 : 0);
    return b;
}

enum class State { WAIT_STILL, ARMED, SWING };

inline V cross(const V& a, const V& b) { return { a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x }; }
inline double dot(const V& a, const V& b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
inline V scale(const V& a, double k) { return { a.x * k, a.y * k, a.z * k }; }
inline V unit(const V& a) { double n = putt::norm(a); return n > 1e-12 ? scale(a, 1 / n) : V{ 0, 0, 0 }; }

class Detector {
public:
    static constexpr double G = 9.81;
    static constexpr double STILL_GYRO = 0.12;   // rad/s
    static constexpr double STILL_ACC = 0.8;     // m/s² away from g
    static constexpr double STILL_TIME = 0.5;    // s
    static constexpr double TRIGGER = 1.0;       // rad/s: moving
    static constexpr double MIN_PEAK = 9.0;      // rad/s (~520 °/s): less is a waggle or a chip
    static constexpr double PRE = 0.8;           // s kept before the trigger (the takeaway is slow)
    static constexpr double MAX_LEN = 3.5;       // s of swing recorded at most
    static constexpr double HANDS = 1.06;        // the hands add a little to the head speed

    double clubLen = 0.95;   // m (from the game: CLUB <id> <len>)
    bool leftHanded = false;
    double gyroRange = 34.9; // rad/s (±2000 °/s); samples near it count as saturated
    std::function<void(State)> onState = [](State) {};
    std::function<void(const Swing&)> onSwing = [](const Swing&) {};
    std::function<void(const char*)> onReject = [](const char*) {};
    State state = State::WAIT_STILL;

    void reset() { set(State::WAIT_STILL); stillStart = -1; buf.clear(); }
    void feedAccel(double ax, double ay, double az) { lastAcc = { ax, ay, az }; }

    void feedGyro(double t, double gx, double gy, double gz) {
        Smp s{ t, { gx, gy, gz } };
        double m = putt::norm(s.w);
        buf.push_back(s);
        switch (state) {
        case State::WAIT_STILL: case State::ARMED: {
            while (!buf.empty() && t - buf.front().t > PRE) buf.pop_front();
            bool still = m < STILL_GYRO && std::fabs(putt::norm(lastAcc) - G) < STILL_ACC;
            if (still) {
                if (stillStart < 0) { stillStart = t; accSum = { 0, 0, 0 }; accN = 0; }
                accSum = { accSum.x + lastAcc.x, accSum.y + lastAcc.y, accSum.z + lastAcc.z }; accN++;
                if (t - stillStart >= STILL_TIME) { refAcc = scale(accSum, 1.0 / accN); refT = t; set(State::ARMED); }
            } else {
                stillStart = -1;
                if (state == State::ARMED && m > TRIGGER) { set(State::SWING); swingStart = t; peak = 0; peakT = t; }
            }
            break;
        }
        case State::SWING: {
            if (m > peak) { peak = m; peakT = t; }
            double dur = t - swingStart;
            if (peak < MIN_PEAK) {
                if (dur > 2.5) { onReject("movimiento lento"); reset(); }
                break;
            }
            if (t - peakT > 0.6 || dur > MAX_LEN) { analyze(); reset(); }
            break;
        }
        }
    }

    // ---- analysis (public for the tests) ----
    struct Smp { double t; V w; };
    std::deque<Smp> buf;

private:
    double stillStart = -1, refT = -1, swingStart = 0, peak = 0, peakT = 0;
    V lastAcc{ 0, 0, G }, accSum{ 0, 0, 0 }, refAcc{ 0, 0, G };
    int accN = 0;
    void set(State s) { if (s != state) { state = s; onState(s); } }

    void analyze() {
        std::vector<Smp> r(buf.begin(), buf.end());
        size_t n = r.size();
        if (n < 40) { onReject("muy corto"); return; }
        // orientation through the swing, from the address (sensor → world, z up)
        std::vector<Q> q(n);
        Q cur = putt::fromGravity(refAcc);
        for (size_t i = 0; i < n; i++) {
            double dt = i ? r[i].t - r[i - 1].t : 0;
            if (dt > 0 && dt < 0.05) cur = putt::integrate(cur, r[i].w, dt);
            q[i] = cur;
        }
        const V up{ 0, 0, 1 };
        Q q0 = putt::fromGravity(refAcc);
        // the head is below the hands at address: the shaft (sensor Z) pointing down
        V zs{ 0, 0, 1 }; if (putt::rotate(q0, zs).z > 0) zs = { 0, 0, -1 };
        V d0 = putt::rotate(q0, zs);
        V sh = unit({ d0.x, d0.y, 0 });
        if (putt::norm(sh) < 0.5) { onReject("palo vertical en el address"); return; }

        // speed per sample, lightly smoothed
        std::vector<double> mag(n);
        for (size_t i = 0; i < n; i++) mag[i] = putt::norm(r[i].w);
        auto sm = [&](size_t i) { double s = 0; int k = 0; for (int j = -1; j <= 1; j++) { long ii = (long)i + j; if (ii >= 0 && ii < (long)n) { s += mag[ii]; k++; } } return s / k; };
        size_t ip = 0; for (size_t i = 0; i < n; i++) if (sm(i) > sm(ip)) ip = i;

        // rough top: slowest moment 120–900 ms before the peak
        long rough = -1; double mn = 1e9;
        for (size_t i = 0; i < ip; i++) { double dtp = r[ip].t - r[i].t; if (dtp < 0.12 || dtp > 0.9) continue; if (sm(i) < mn) { mn = sm(i); rough = (long)i; } }
        if (rough < 0) { onReject("no encontre el top"); return; }
        // takeaway: walk back from the backswing's hump to where it began
        size_t bp = rough; for (long i = 0; i < rough; i++) if (r[rough].t - r[i].t < 1.6 && sm(i) > sm(bp)) bp = i;
        size_t st = bp; while (st > 0 && sm(st) > 0.08 * sm(bp)) st--;
        // precise top: rotation about the backswing's main axis changes sign
        V ax{ 0, 0, 0 }; for (size_t i = st; i <= (size_t)rough; i++) ax = { ax.x + r[i].w.x, ax.y + r[i].w.y, ax.z + r[i].w.z };
        ax = unit(ax);
        double tTop = r[rough].t;
        { size_t wp = st; for (size_t i = st; i <= (size_t)rough; i++) if (dot(r[i].w, ax) > dot(r[wp].w, ax)) wp = i;
          for (size_t i = wp + 1; i < ip; i++) { double a = dot(r[i - 1].w, ax), b = dot(r[i].w, ax);
              if (a > 0 && b <= 0) { tTop = r[i - 1].t + (r[i].t - r[i - 1].t) * a / (a - b); break; } } }
        double topDeg = 0; for (size_t i = st; r[i].t <= tTop && i < n; i++) topDeg = std::max(topDeg, putt::deg(std::acos(std::max(-1.0, std::min(1.0, dot(putt::rotate(q[i], zs), d0))))));

        // impact: shaft back closest to its address direction, from 60 ms before the peak to 40 ms after
        size_t ii = ip; double best = 1e9;
        for (size_t i = 0; i < n; i++) { double dtp = r[i].t - r[ip].t; if (dtp < -0.06 || dtp > 0.04) continue;
            double a = std::acos(std::max(-1.0, std::min(1.0, dot(putt::rotate(q[i], zs), d0)))); if (a < best) { best = a; ii = i; } }
        if (putt::deg(best) > 25) ii = ip;
        double tImpact = r[ii].t;

        // saturation: estimate the true peak with a parabola through the samples around the flat top
        bool sat = false; double wPeak = mag[ii];
        for (size_t i = (ii > 8 ? ii - 8 : 0); i < std::min(n, ii + 8); i++)
            if (std::fabs(r[i].w.x) > 0.97 * gyroRange || std::fabs(r[i].w.y) > 0.97 * gyroRange || std::fabs(r[i].w.z) > 0.97 * gyroRange) sat = true;
        if (sat) {
            std::vector<std::pair<double, double>> pts;
            for (size_t i = (ip > 40 ? ip - 40 : 0); i < std::min(n, ip + 40); i++) {
                bool s = std::fabs(r[i].w.x) > 0.97 * gyroRange || std::fabs(r[i].w.y) > 0.97 * gyroRange || std::fabs(r[i].w.z) > 0.97 * gyroRange;
                if (!s && mag[i] > 0.6 * mag[ip]) pts.push_back({ r[i].t - r[ip].t, mag[i] });
            }
            if (pts.size() >= 4) {   // least squares a + b t + c t²
                double S[5] = { 0 }, T[3] = { 0 };
                for (auto& p : pts) { double x = 1; for (int k = 0; k < 5; k++) { if (k < 3) T[k] += x * p.second; S[k] += x; x *= p.first; } }
                double A[3][4] = { { S[0], S[1], S[2], T[0] }, { S[1], S[2], S[3], T[1] }, { S[2], S[3], S[4], T[2] } };
                for (int c = 0; c < 3; c++) for (int rr = c + 1; rr < 3; rr++) { double f = A[rr][c] / A[c][c]; for (int k = c; k < 4; k++) A[rr][k] -= f * A[c][k]; }
                double cc = A[2][3] / A[2][2], bb = (A[1][3] - A[1][2] * cc) / A[1][1], aa = (A[0][3] - A[0][1] * bb - A[0][2] * cc) / A[0][0];
                if (cc < 0) { double tp = -bb / (2 * cc); double est = aa + bb * tp + cc * tp * tp; if (est > wPeak && est < 2.2 * gyroRange) wPeak = est; }
            }
        }

        // between samples: where the head crosses its address position (the face turns ~2° per ms)
        Q qi = q[ii]; V wi = r[ii].w;
        {
            V vd = unit(cross(putt::rotate(q[ii], r[ii].w), putt::rotate(q[ii], zs)));
            auto f = [&](size_t i) { V di = putt::rotate(q[i], zs); return dot({ di.x - d0.x, di.y - d0.y, di.z - d0.z }, vd); };
            for (size_t i = (ii > 3 ? ii - 3 : 1); i + 1 < n && i <= ii + 3; i++) {
                double a = f(i), b = f(i + 1);
                if (a <= 0 && b > 0) {
                    double u = a / (a - b), h = (r[i + 1].t - r[i].t) * u;
                    qi = putt::integrate(q[i], r[i + 1].w, h);
                    wi = { r[i].w.x + (r[i + 1].w.x - r[i].w.x) * u, r[i].w.y + (r[i + 1].w.y - r[i].w.y) * u, r[i].w.z + (r[i + 1].w.z - r[i].w.z) * u };
                    tImpact = r[i].t + h;
                    break;
                }
            }
        }
        // at impact
        V w = putt::rotate(qi, wi), d = putt::rotate(qi, zs);
        double scaleW = putt::norm(wi) > 1e-6 ? wPeak / putt::norm(wi) : 1;
        V v = scale(cross(w, scale(d, clubLen)), sat ? scaleW : 1.0);   // head velocity from the club's rotation
        V tgt = unit(cross(up, sh)); if (dot(tgt, v) < 0) tgt = scale(tgt, -1);
        V left = cross(up, tgt);
        V fs = putt::rotate(putt::conj(q0), tgt);            // the face's normal (square at address), in the sensor
        V nf = putt::rotate(qi, fs);
        double flip = leftHanded ? -1 : 1;
        Swing s;
        s.speed = putt::norm(v) * HANDS;
        s.faceDeg = flip * putt::deg(std::atan2(dot(nf, left), dot(nf, tgt)));
        s.pathDeg = flip * putt::deg(std::atan2(dot(v, left), dot(v, tgt)));
        s.attackDeg = putt::deg(std::atan2(dot(v, up), std::hypot(dot(v, tgt), dot(v, left))));
        s.backMs = (int)std::lround((tTop - r[st].t) * 1000);
        s.downMs = (int)std::lround((tImpact - tTop) * 1000);
        s.tempo = s.downMs > 0 ? (double)s.backMs / s.downMs : 0;
        s.topDeg = topDeg; s.saturated = sat;
        if (s.backMs < 300) onReject("subida muy corta");
        else if (s.backMs > 2500) onReject("subida muy larga");
        else if (s.downMs < 100) onReject("bajada muy corta");
        else if (s.downMs > 800) onReject("bajada muy larga");
        else onSwing(s);
    }
};

}  // namespace swing
