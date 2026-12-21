// g++ -O2 -std=c++17 -I src test/native/hover_then_putt.cpp -o hover && ./hover
// Armed, then 10 s at address with a slight tremor (not still, below the trigger), then a putt.
// Up to fw 0.3 the orientation history grew all that time (~16 KB/s) until the stick ran out of RAM and restarted.
#include "putt.h"
#include <cstdio>
#include <cmath>
int main() {
    putt::Detector d; int putts = 0; size_t maxHist = 0;
    d.onPutt = [&](const putt::Putt& p) { putts++; printf("putt back=%.1f tempo=%.2f\n", p.backDeg, p.tempo); };
    d.onReject = [](const char* w, const putt::Putt&) { printf("reject: %s\n", w); };
    const double dt = 1.0 / 400, R = M_PI / 180, T0 = 11.5;
    auto th = [&](double t) -> double {
        if (t < 1.5) return 0;
        if (t < T0) return 0.25 * R * std::sin(2 * M_PI * 6 * t);           // tremor: ~9°/s
        if (t < T0 + 0.7) { double x = (t - T0) / 0.7; return 10 * R * (1 - std::cos(M_PI * x)) / 2; }
        if (t < T0 + 1.26) { double x = (t - T0 - 0.7) / 0.35; return 10 * R * std::cos(M_PI / 2 * x); }
        return 10 * R * std::cos(M_PI / 2 * 1.6);
    };
    for (double t = 0; t < T0 + 2.5; t += dt) {
        double a = th(t), w = (th(t + dt / 2) - th(t - dt / 2)) / dt;
        d.feedAccel(0, 9.81 * std::sin(a), 9.81 * std::cos(a));
        // tremor on a second axis, a quarter turn out of phase: |w| stays ~0.1 rad/s, never "still"
        double wy = (t > 1.5 && t < T0) ? 0.25 * R * 2 * M_PI * 6 * std::cos(2 * M_PI * 6 * t + M_PI / 2) : 0.0;
        d.feedGyro(t, w, wy, 0);
        maxHist = std::max(maxHist, d.histSize());
    }
    printf("putts=%d  max history=%zu samples (%zu KB)\n", putts, maxHist, maxHist * sizeof(double) * 3 / 1024);
    return putts == 1 && maxHist < 2500 ? 0 : 1;
}
