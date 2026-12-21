// g++ -O2 -std=c++17 -I src test/native/settle_then_putt.cpp -o settle && ./settle   (exit 0: the putt after a small settle is measured)
#include "putt.h"
#include <cstdio>
#include <cmath>
// still 1.5 s, a 2° settle that comes back (0.3 s), only 0.15 s still, then a 10° putt (0.7 s back, 0.35 s down)
int main() {
    putt::Detector d; int putts = 0; double back = 0;
    d.onPutt = [&](const putt::Putt& p) { putts++; back = p.backDeg; printf("putt back=%.1f tempo=%.2f face=%.2f\n", p.backDeg, p.tempo, p.faceDeg); };
    d.onReject = [](const char* w, const putt::Putt&) { printf("reject: %s\n", w); };
    const double dt = 1.0 / 400, R = M_PI / 180;
    auto th = [&](double t) -> double {
        if (t < 1.5) return 0;
        if (t < 1.8) { double x = (t - 1.5) / 0.3; return 2 * R * std::sin(M_PI * x); }
        if (t < 1.95) return 0;
        double t0 = 1.95;
        if (t < t0 + 0.7) { double x = (t - t0) / 0.7; return 10 * R * (1 - std::cos(M_PI * x)) / 2; }
        if (t < t0 + 0.7 + 0.56) { double x = (t - t0 - 0.7) / 0.35; return 10 * R * std::cos(M_PI / 2 * x); }
        return 10 * R * std::cos(M_PI / 2 * 1.6);
    };
    for (double t = 0; t < 4; t += dt) {
        double a = th(t), w = (th(t + dt / 2) - th(t - dt / 2)) / dt;
        d.feedAccel(0, 9.81 * std::sin(a), 9.81 * std::cos(a));
        d.feedGyro(t, w, 0, 0);
    }
    printf("putts=%d\n", putts);
    return putts == 1 && std::fabs(back - 10) < 1.5 ? 0 : 1;
}
