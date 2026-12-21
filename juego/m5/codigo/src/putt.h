// Putting stroke detector: a C++ port of PuttDetector.kt (watch app), same algorithm and constants.
// Pure C++ (no Arduino), so it is tested on a PC with the putts recorded on the watch (test/native).
//
//  - Still at address: gravity gives "up" and the gyro bias is averaged out.
//  - Moving: the gyro is integrated (quaternions) from that address orientation.
//  - Pendulum angle = rotation about the horizontal axis of the backswing.
//  - Face = rotation about the vertical at impact; impact = the shock of the ball on the
//    accelerometer, or, without one, the pendulum back at its address angle.
// Units: time s, accelerometer m/s², gyro rad/s, any right-handed sensor frame.
#pragma once
#include <array>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <deque>
#include <functional>
#include <string>
#include <vector>

namespace putt {

struct Q { double w = 1, x = 0, y = 0, z = 0; };
struct V { double x = 0, y = 0, z = 0; };

inline Q mul(const Q& a, const Q& b) {
    return { a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z,
             a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
             a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
             a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w };
}
inline Q conj(const Q& a) { return { a.w, -a.x, -a.y, -a.z }; }
inline Q qnorm(const Q& a) { double n = std::sqrt(a.w * a.w + a.x * a.x + a.y * a.y + a.z * a.z); return { a.w / n, a.x / n, a.y / n, a.z / n }; }
inline double norm(const V& v) { return std::sqrt(v.x * v.x + v.y * v.y + v.z * v.z); }
inline V rotate(const Q& q, const V& v) { Q r = mul(mul(q, { 0, v.x, v.y, v.z }), conj(q)); return { r.x, r.y, r.z }; }
inline Q integrate(const Q& q, const V& w, double dt) {
    double m = norm(w);
    if (m < 1e-12 || dt == 0.0) return q;
    double h = m * dt / 2, s = std::sin(h) / m;
    return qnorm(mul(q, { std::cos(h), w.x * s, w.y * s, w.z * s }));
}
/** Rotation angle of r about the unit axis n, in (−π, π]. */
inline double twist(const Q& r, const V& n) {
    double ang = 2 * std::atan2(r.x * n.x + r.y * n.y + r.z * n.z, r.w);
    if (ang > M_PI) ang -= 2 * M_PI;
    if (ang < -M_PI) ang += 2 * M_PI;
    return ang;
}
/** Quaternion (sensor → world) that takes the measured gravity to +Z. */
inline Q fromGravity(const V& a) {
    double n = norm(a), vx = a.x / n, vy = a.y / n, vz = a.z / n;
    if (vz < -0.9999) return { 0, 1, 0, 0 };
    return qnorm({ 1 + vz, vy, -vx, 0 });
}
/** Angle to (−π, π]. */
inline double wrap(double a) { double x = std::fmod(a, 2 * M_PI); if (x > M_PI) x -= 2 * M_PI; if (x <= -M_PI) x += 2 * M_PI; return x; }
inline double deg(double r) { return r * 180.0 / M_PI; }
inline double rad(double d) { return d * M_PI / 180.0; }

struct Putt {
    double faceDeg = 0, tempo = 0, speed = 0, backDeg = 0;
    int backMs = 0, downMs = 0;
    long long ts = 0;
    bool shock = false;
    double pathDeg = NAN;   // + out-to-in (left for a right-hander), NaN: not calibrated
    double pathRaw = NAN;   // uncalibrated direction (deg, sensor frame), for the calibration
};

/** Same text as the watch and phone: face,tempo,speed,back,backMs,downMs,ts,shock,path */
inline std::string encode(const Putt& p) {
    char b[160];
    snprintf(b, sizeof b, "%.2f,%.2f,%.3f,%.1f,%d,%d,%lld,%d,%.2f", p.faceDeg, p.tempo, p.speed, p.backDeg, p.backMs, p.downMs,
             p.ts, p.shock ? 1 : 0, p.pathDeg);
    std::string s = b;
    // the phone reads "NaN" (Kotlin's toDoubleOrNull); printf writes "nan"
    if (std::isnan(p.pathDeg)) s = s.substr(0, s.rfind(',') + 1) + "NaN";
    return s;
}

/** The head seen from above (m): along the target line (+ towards the target) and side (+ left for a right-hander). */
struct Trace {
    std::vector<float> along, side;
    int top = -1, impact = -1;
    bool leftHanded = false;
    /** "top|impact|along,side;…[|L]" in mm, as the phone reads it. */
    std::string encode() const {
        std::string s = std::to_string(top) + "|" + std::to_string(impact) + "|";
        char b[40];
        for (size_t i = 0; i < along.size(); i++) {
            snprintf(b, sizeof b, "%s%.0f,%.1f", i ? ";" : "", along[i] * 1000.0, side[i] * 1000.0);
            s += b;
        }
        if (leftHanded) s += "|L";
        return s;
    }
};

enum class State { WAIT_STILL, ARMED, BACKSWING, DOWNSWING };

class Detector {
public:
    static constexpr double G = 9.81;
    static constexpr double STILL_GYRO = 0.07;   // rad/s
    static constexpr double STILL_ACC = 0.5;     // m/s² away from g
    static constexpr double STILL_TIME = 0.4;    // s
    static constexpr double TRIGGER = 0.20;      // rad/s: the stroke has started
    static constexpr double LEVER = 1.1;         // shoulders (pivot) to putter head, m
    static constexpr double RAW_SECONDS = 3.5;   // raw kept for the trace (RAM: float samples)
    static constexpr double SHOCK_JUMP = 6.0;    // jump of |a| between two samples (m/s²)
    static constexpr double SHOCK_BEFORE = 0.04, SHOCK_AFTER = 0.08;
    static constexpr double PATH_WINDOW = 0.08;  // path: head direction averaged this long before impact
    static constexpr double TRACE_AFTER = 0.3;   // the trace goes on this long after impact
    static constexpr double TRACE_STEP = 0.01;   // trace points every 10 ms (keeps the message short)
    /**
     * After a movement too small to be a putt (settling the putter, a forward press, the mount
     * wobbling), stay armed with the same address reference instead of asking for stillness again,
     * if that reference is younger than this (s). Else the real stroke that follows right away was lost.
     */
    static constexpr double REARM_WINDOW = 4.0;
    static constexpr double SMALL_BACK = 3.5;
    static constexpr double HIST_ARMED = 1.5;    // s of orientation kept while armed, before the stroke    // deg: less is not a putt

    bool leftHanded = false;
    double pathOffset = NAN;
    std::function<void(State)> onState = [](State) {};
    std::function<void(const Putt&)> onPutt = [](const Putt&) {};
    std::function<void(const char*, const Putt&)> onReject = [](const char*, const Putt&) {};

    State state = State::WAIT_STILL;

    void reset() { state = State::WAIT_STILL; stillStart = -1; refT = -1; lastT = -1; hist.clear(); pre.clear(); raw.clear(); near.clear(); hasCross = false; }

    size_t histSize() const { return hist.size(); }

    void feedAccel(double ax, double ay, double az) { lastAcc = { ax, ay, az }; }

    void feedGyro(double t, double gx, double gy, double gz) {
        double dt = lastT < 0 ? 0.0 : t - lastT;
        lastT = t;
        if (dt <= 0 || dt > 0.05) dt = 0.0;
        V a = lastAcc;
        raw.push_back({ (float)(t - t0raw()), (float)a.x, (float)a.y, (float)a.z, (float)gx, (float)gy, (float)gz });
        while (!raw.empty() && t - rawT(raw.front()) > RAW_SECONDS) raw.pop_front();

        double rawW = std::sqrt(gx * gx + gy * gy + gz * gz);
        bool still = rawW < STILL_GYRO && std::fabs(norm(a) - G) < STILL_ACC;
        V w { gx - bias.x, gy - bias.y, gz - bias.z };
        double wMag = norm(w);

        switch (state) {
        case State::WAIT_STILL:
        case State::ARMED:
            if (still) {
                if (stillStart < 0) { stillStart = t; stillN = 0; accSum = {}; gyrSum = {}; }
                accSum.x += a.x; accSum.y += a.y; accSum.z += a.z;
                gyrSum.x += gx; gyrSum.y += gy; gyrSum.z += gz;
                stillN++;
                if (t - stillStart >= STILL_TIME) {
                    bias = { gyrSum.x / stillN, gyrSum.y / stillN, gyrSum.z / stillN };
                    q0 = fromGravity({ accSum.x / stillN, accSum.y / stillN, accSum.z / stillN });
                    q = q0; refT = t;
                    if (state != State::ARMED) setState(State::ARMED);
                    if (t - stillStart > 1.0) stillStart = -1;  // sliding window: follows small adjustments
                }
                lastStillT = t;
                hist.clear();
                pre.push_back({ t, w });
                while (!pre.empty() && t - pre.front().t > 0.6) pre.pop_front();
            } else {
                stillStart = -1;
                if (state == State::ARMED) {
                    if (hist.empty()) hist.push_back({ lastStillT, q });
                    q = integrate(q, w, dt); hist.push_back({ t, q });
                    // armed but not quite still (hands, a loose mount): keep only the last moments, or the
                    // history grows until memory runs out and the stick restarts (fw 0.1-0.3)
                    while (hist.size() > 2 && t - hist.front().t > HIST_ARMED) hist.pop_front();
                    if (wMag > TRIGGER) {
                        V ww = rotate(q, w);
                        double h = std::hypot(ww.x, ww.y);
                        if (h > TRIGGER * 0.6) {
                            u = { ww.x / h, ww.y / h, 0 };
                            thetaMax = 0; thetaPrev = swingAngle(); facePrev = faceAngle();
                            tStart = lastStillT;
                            setState(State::BACKSWING);
                        }
                    }
                }
            }
            break;

        case State::BACKSWING: {
            q = integrate(q, w, dt); hist.push_back({ t, q });
            double th = swingAngle();
            if (th > thetaMax) { thetaMax = th; tTop = t; }
            if (thetaMax > rad(1.0) && th < thetaMax - rad(0.4)) { tStart = findStart(); near.clear(); hasCross = false; setState(State::DOWNSWING); }
            else if (t - tStart > 3.0) { if (thetaMax >= rad(1.5)) onReject("subida de mas de 3 s", cross); abort(); }
            thetaPrev = th; facePrev = faceAngle(); sPrev = swingRate(w);
            break;
        }

        case State::DOWNSWING: {
            q = integrate(q, w, dt);
            double th = swingAngle(), face = faceAngle(), s = swingRate(w);
            V ww = rotate(q, w);
            near.push_back({ t, face, norm(a), -ww.y, ww.x });
            while (near.size() > 2 && t - near.front().t > 0.25) near.pop_front();
            if (!hasCross) {
                if (th <= 0) {
                    double f = thetaPrev - th > 0 ? thetaPrev / (thetaPrev - th) : 1.0;  // interpolate the zero crossing
                    tCross = (t - dt) + f * dt;
                    double back = tTop - tStart, down = tCross - tTop;
                    cross = Putt();
                    cross.faceDeg = deg(facePrev + f * (face - facePrev));
                    cross.tempo = back / down;
                    cross.speed = std::fabs(sPrev + f * (s - sPrev)) * LEVER;
                    cross.backDeg = deg(thetaMax);
                    cross.backMs = (int)(back * 1000); cross.downMs = (int)(down * 1000);
                    hasCross = true;
                } else if (t - tTop > 2.0) { if (thetaMax >= rad(1.5)) onReject("no volvio al address", cross); abort(); }
                else { thetaPrev = th; facePrev = face; sPrev = s; }
            }
            if (hasCross) {
                int k = findShock();
                if (k >= 0 || t - tCross > SHOCK_AFTER) finish(k);
            }
            break;
        }
        }
    }

    /** The last putt seen from above, integrated again from the raw data (call it TRACE_AFTER s after the putt). */
    bool trace(Trace& out) const {
        if (!hasLast) return false;
        Q qq = lastQ0;
        out = Trace();
        double x = 0, y = 0, tPrev = -1, nextPt = -1;
        double c = std::cos(rad(lastDir)), sn = std::sin(rad(lastDir));
        int flip = lastLefty ? -1 : 1;
        for (const auto& r : raw) {
            double t = rawT(r);
            if (t < lastStart) continue;
            if (t > lastImpact + TRACE_AFTER) break;
            if (tPrev >= 0 && t - tPrev >= 0 && t - tPrev <= 0.05) {
                V w { r[4] - lastBias.x, r[5] - lastBias.y, r[6] - lastBias.z };
                qq = integrate(qq, w, t - tPrev);
                V ww = rotate(qq, w);
                x += -ww.y * LEVER * (t - tPrev); y += ww.x * LEVER * (t - tPrev);
            }
            tPrev = t;
            if (nextPt >= 0 && t < nextPt && !(out.top < 0 && t >= lastTop) && !(out.impact < 0 && t >= lastImpact)) continue;
            nextPt = t + TRACE_STEP * 0.9;  // samples are not exactly 10 ms apart
            if (out.top < 0 && t >= lastTop) out.top = (int)out.along.size();
            if (out.impact < 0 && t >= lastImpact) out.impact = (int)out.along.size();
            out.along.push_back((float)(x * c + y * sn)); out.side.push_back((float)((-x * sn + y * c) * flip));
        }
        out.leftHanded = lastLefty;
        return out.along.size() >= 10 && out.top >= 0 && out.impact >= 0;
    }

    /** Why this is not a putt, or nullptr if it is (same rules as the watch). */
    static const char* rejectReason(const Putt& p) {
        if (p.backDeg < SMALL_BACK) return "subida muy corta";
        if (p.backMs < 350) return "subida muy rapida";
        if (p.downMs < 200) return "bajada muy rapida";
        if (p.backMs > 2500 || p.downMs > 1500) return "movimiento muy lento";
        if (p.backDeg >= 40) return "no parece un putt";
        if (std::fabs(p.faceDeg) >= 20) return "cara fuera de rango";
        if (p.tempo < 0.7 || p.tempo > 5.0) return "tempo fuera de rango";
        return nullptr;
    }

    /** Pendulum angle now (deg), for the live screen. */
    double liveSwingDeg() const { return state == State::BACKSWING || state == State::DOWNSWING ? deg(swingAngle()) : 0; }
    double liveFaceDeg() const { return state == State::ARMED || state == State::BACKSWING || state == State::DOWNSWING ? deg(faceAngle()) * (leftHanded ? -1 : 1) : 0; }

private:
    /** Orientation history, floats to save RAM (the M5 has ~100 KB free with the screen and Bluetooth). */
    struct TQ {
        double t; float w, x, y, z;
        TQ(double t_, const Q& q_) : t(t_), w((float)q_.w), x((float)q_.x), y((float)q_.y), z((float)q_.z) {}
        Q q() const { Q r; r.w = w; r.x = x; r.y = y; r.z = z; return r; }
    };
    struct TW { double t; V w; };
    struct Near { double t, face, amag, vx, vy; };
    typedef std::array<float, 7> Raw;

    double refT = -1;  // when the address reference q0 was taken
    double stillStart = -1; V accSum, gyrSum; int stillN = 0; V bias;
    Q q0, q; double lastT = -1, lastStillT = 0; V lastAcc { 0, 0, G };
    V u; double tStart = 0, tTop = 0, thetaMax = 0, thetaPrev = 0, facePrev = 0, sPrev = 0;
    std::deque<Near> near;
    bool hasLast = false; Q lastQ0; V lastBias; double lastStart = 0, lastTop = 0, lastImpact = 0, lastDir = 0; bool lastLefty = false;
    bool hasCross = false; Putt cross; double tCross = 0;
    std::deque<TQ> hist; std::deque<TW> pre;
    // raw samples as floats, time relative to the first one (float seconds stay precise for hours)
    std::deque<Raw> raw; double rawBase = -1;
    double t0raw() { if (rawBase < 0) rawBase = lastT; return rawBase; }
    double rawT(const Raw& r) const { return rawBase + r[0]; }

    int findShock() const {
        for (size_t k = 1; k < near.size(); k++) {
            double tk = near[k].t;
            if (tk < tCross - SHOCK_BEFORE || tk > tCross + SHOCK_AFTER) continue;
            if (std::fabs(near[k].amag - near[k - 1].amag) > SHOCK_JUMP) return (int)k;
        }
        return -1;
    }

    void finish(int k) {
        Putt p = cross;
        if (k >= 1) {
            const Near& before = near[k - 1];
            double tImp = (before.t + near[k].t) / 2;
            double back = tTop - tStart, down = tImp - tTop;
            p.faceDeg = deg(before.face); p.tempo = back / down; p.downMs = (int)(down * 1000); p.shock = true;
        }
        double tEnd = k >= 1 ? near[k - 1].t : tCross;
        double vx = 0, vy = 0;
        for (const auto& r : near) if (r.t > tEnd - PATH_WINDOW && r.t <= tEnd + 1e-6) { vx += r.vx; vy += r.vy; }
        p.pathRaw = (vx == 0 && vy == 0) ? NAN : deg(std::atan2(vy, vx));
        if (!std::isnan(pathOffset)) p.pathDeg = deg(wrap(rad(p.pathRaw - pathOffset)));
        hasLast = true; lastQ0 = q0; lastBias = bias; lastStart = tStart; lastTop = tTop; lastImpact = tEnd;
        lastDir = !std::isnan(pathOffset) ? pathOffset : !std::isnan(p.pathRaw) ? p.pathRaw : 0.0; lastLefty = leftHanded;
        if (leftHanded) { p.faceDeg = -p.faceDeg; p.pathDeg = -p.pathDeg; }
        hasCross = false;
        stillStart = -1;
        const char* why = rejectReason(p);
        if (why && p.backDeg < SMALL_BACK && refT >= 0 && lastT - refT < REARM_WINDOW) {
            // a small movement that came back to address: still armed, same reference, nothing to report
            hist.clear(); lastStillT = lastT; setState(State::ARMED);
            return;
        }
        setState(State::WAIT_STILL);
        if (!why) onPutt(p); else if (p.backDeg >= 1.5) onReject(why, p);
    }

    void abort() { stillStart = -1; hasCross = false; setState(State::WAIT_STILL); }
    void setState(State s) { state = s; onState(s); }

    double findStart() {
        if (!hist.empty()) {
            double t0 = hist[0].t;
            double tPre = refineStart(t0);
            if (tPre < t0) return tPre;  // it was already moving while it looked still
        }
        double thr = std::max(rad(0.05), 0.003 * thetaMax);
        Q cq0 = conj(q0);
        double tPrev = -1, thPrev = 0;
        for (int i = (int)hist.size() - 1; i >= 0; i--) {
            const TQ& h = hist[i];
            if (h.t > tTop) continue;
            double th = twist(mul(h.q(), cq0), u);
            if (th < thr) {
                if (tPrev < 0) return h.t;
                return h.t + (thr - th) / (thPrev - th) * (tPrev - h.t);
            }
            tPrev = h.t; thPrev = th;
        }
        return hist.empty() ? tTop : hist[0].t;
    }

    double refineStart(double fallback) const {
        double start = fallback;
        for (int i = (int)pre.size() - 1; i >= 2; i--) {
            double sAvg = 0;
            for (int k = 0; k <= 2; k++) { V ww = rotate(q0, pre[i - k].w); sAvg += (ww.x * u.x + ww.y * u.y) / 3; }
            if (sAvg < 0.015) break;
            start = pre[i].t;
        }
        return start;
    }

    Q rel() const { return mul(q, conj(q0)); }
    double faceAngle() const { return twist(rel(), { 0, 0, 1 }); }
    double swingAngle() const { return twist(rel(), u); }
    double swingRate(const V& w) const { V ww = rotate(q, w); return ww.x * u.x + ww.y * u.y; }
};

/** Path calibration from straight putts: the mean raw direction (deg) and the spread (deg). */
inline void pathCalibration(const std::vector<double>& raws, double& mean, double& sd) {
    double x = 0, y = 0;
    for (double r : raws) { x += std::cos(rad(r)); y += std::sin(rad(r)); }
    mean = deg(std::atan2(y, x));
    double ss = 0;
    for (double r : raws) { double d = deg(wrap(rad(r - mean))); ss += d * d; }
    sd = raws.size() > 1 ? std::sqrt(ss / (raws.size() - 1)) : 0.0;
}

}  // namespace putt
