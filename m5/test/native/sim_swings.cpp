// Simulated full swings for swing.h: a club turning in its swing plane, with the face opening on the
// way up and coming back at impact, the plane rotated about the vertical (path), the gyro clipped at
// ±2000 °/s like the MPU6886 and a little noise. Compares what the detector finds with the truth.
// Build: g++ -O2 -std=c++17 -I../../src sim_swings.cpp -o sim_swings && ./sim_swings
#include "swing.h"
#include <random>
using namespace putt;
using swing::cross; using swing::dot; using swing::scale; using swing::unit;

static Q axisAngle(V a, double ang) { a = unit(a); double s = std::sin(ang / 2); return { std::cos(ang / 2), a.x * s, a.y * s, a.z * s }; }

struct Case { const char* name; double len, lieDeg, wImp, faceDeg, pathDeg, backT, downT; bool lefty; };

int main() {
    std::mt19937 rng(3); std::normal_distribution<double> nz(0, 0.01);
    Case cases[] = {
        { "7i recto",          0.95, 62, 30, 0, 0, 0.85, 0.28, false },
        { "7i cara abierta",   0.95, 62, 30, -3, 0, 0.85, 0.28, false },
        { "7i fuera-dentro",   0.95, 62, 30, 0, 4, 0.85, 0.28, false },
        { "driver lento",      1.15, 52, 30, 1.5, -2, 0.95, 0.30, false },
        { "driver satura",     1.15, 52, 42, 0, 0, 0.90, 0.27, false },
        { "PW zurda cerrada",  0.91, 64, 26, 2.5, 3, 0.80, 0.30, true },
    };
    int fails = 0;
    for (auto& c : cases) {
        const double RATE = 400, SUB = 10, dt = 1 / (RATE * SUB), g = 9.81, range = 34.9;
        double lie = rad(c.lieDeg), m = c.lefty ? -1 : 1;
        // world: z up; golfer faces +x; target +y for a right-hander (−y for a left-hander)
        V d0{ std::cos(lie), 0, -std::sin(lie) };               // shaft, hands → head
        V tgt{ 0, m, 0 }, up{ 0, 0, 1 }, left = cross(up, tgt);
        V np = unit(cross(d0, tgt));                            // plane normal: +θ turns the head towards the target
        // sensor → world at address: sensor −Z along the shaft (towards the head), rolled 37° on the mount
        Q R0 = mul(axisAngle(d0, rad(37)), [&] { V z{ 0, 0, -1 }; V a = cross(z, d0); double an = std::acos(dot(z, d0)); return putt::norm(a) < 1e-9 ? Q{} : axisAngle(a, an); }());
        Q R = R0;
        double thTop = -rad(250), tA = 1.0, tTop = tA + c.backT, tImp = tTop + c.downT, tEnd = tImp + 0.9;
        double p = c.wImp * c.downT / std::fabs(thTop);
        double faceTop = rad(80), faceImp = rad(c.faceDeg) * m * -1;   // twist about the shaft that gives the face angle (sign checked below)
        auto theta = [&](double t) {
            if (t < tA) return 0.0;
            if (t < tTop) return thTop * (1 - std::cos(M_PI * (t - tA) / c.backT)) / 2;
            if (t < tImp) { double u = (t - tTop) / c.downT; return thTop * (1 - std::pow(u, p)); }
            double s = t - tImp; return c.wImp * s - 0.5 * (c.wImp / 0.7) * s * s * (s < 0.7 ? 1 : 0);
        };
        auto phi = [&](double t) {   // opens on the way up, squares (plus the face angle) at impact, keeps closing after
            double th = theta(t), k = t < tTop ? 0 : t < tImp ? std::pow((t - tTop) / c.downT, 2) : 1;
            return t < tImp ? faceTop * th / thTop + faceImp * k : faceImp - 0.8 * (th / std::fabs(thTop)) * faceTop; };
        auto normal = [&](double t) {   // the plane turns about the vertical by the path angle during the downswing
            double k = t < tTop ? 0 : t < tImp ? std::pow((t - tTop) / c.downT, 2) : 1;
            return putt::rotate(axisAngle(up, rad(c.pathDeg) * m * k), np);
        };
        swing::Detector det; det.clubLen = c.len; det.leftHanded = c.lefty;
        bool got = false; swing::Swing out; const char* rej = nullptr;
        det.onSwing = [&](const swing::Swing& s) { got = true; out = s; };
        det.onReject = [&](const char* w) { rej = w; };
        double truthFace = 0, truthPath = 0, truthAtk = 0, truthSpeed = 0; bool truthDone = false;
        for (long i = 0; i * dt < tEnd + 0.8; i++) {
            double t = i * dt;
            V n = normal(t), d = putt::rotate(R, { 0, 0, -1 });
            double thd = (theta(t + dt) - theta(t)) / dt, phd = (phi(t + dt) - phi(t)) / dt;
            V w = { n.x * thd + d.x * phd, n.y * thd + d.y * phd, n.z * thd + d.z * phd };   // world angular velocity
            if (!truthDone && t >= tImp) {
                truthDone = true;
                V v = cross(w, scale(d, c.len));
                V fn = putt::rotate(mul(R, conj(R0)), tgt);
                truthFace = m * deg(std::atan2(dot(fn, left), dot(fn, tgt)));
                truthPath = m * deg(std::atan2(dot(v, left), dot(v, tgt)));
                truthAtk = deg(std::atan2(dot(v, up), std::hypot(dot(v, tgt), dot(v, left))));
                truthSpeed = putt::norm(v);
            }
            if (i % (long)SUB == 0) {
                V ws = putt::rotate(conj(R), w);
                ws = { std::max(-range, std::min(range, ws.x + nz(rng))), std::max(-range, std::min(range, ws.y + nz(rng))), std::max(-range, std::min(range, ws.z + nz(rng))) };
                V a = putt::rotate(conj(R), { 0, 0, g });
                if (putt::norm(w) > 0.5) a = { 150, -150, 150 };   // saturated in the swing
                det.feedAccel(a.x, a.y, a.z);
                det.feedGyro(t, ws.x, ws.y, ws.z);
            }
            R = qnorm(mul(axisAngle(w, putt::norm(w) * dt), R));
        }
        if (!got) { printf("%-18s NO SWING (%s)\n", c.name, rej ? rej : "-"); fails++; continue; }
        double eS = out.speed / (truthSpeed * swing::Detector::HANDS) - 1;
        bool ok = std::fabs(eS) < 0.06 && std::fabs(out.faceDeg - truthFace) < 1.0 && std::fabs(out.pathDeg - truthPath) < 1.5 &&
                  std::fabs(out.backMs - c.backT * 1000) < 40 && std::fabs(out.downMs - c.downT * 1000) < 25;
        if (!ok) fails++;
        printf("%-18s %s speed %.1f (truth %.1f×%.2f) face %+.2f (%+.2f) path %+.2f (%+.2f) attack %+.1f (%+.1f) back %d down %d top %.0f sat %d\n",
               c.name, ok ? "ok  " : "FAIL", out.speed, truthSpeed, swing::Detector::HANDS, out.faceDeg, truthFace, out.pathDeg, truthPath,
               out.attackDeg, truthAtk, out.backMs, out.downMs, out.topDeg, out.saturated);
    }
    printf("%s\n", fails ? "SOME FAILED" : "ALL OK");
    return fails ? 1 : 0;
}
