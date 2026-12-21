// Runs the C++ detector over putts recorded on the watch (CSV: ts,t,ax,ay,az,gx,gy,gz) and prints
// what it finds, one line per recording: ts face tempo back backMs downMs shock pathRaw
// Build: g++ -O2 -std=c++17 -I../../src run_putts.cpp -o run_putts
#include "putt.h"
#include <fstream>
#include <iostream>
#include <map>
#include <sstream>

int main(int argc, char** argv) {
    for (int f = 1; f < argc; f++) {
        std::ifstream in(argv[f]);
        std::string line; std::getline(in, line);
        std::map<long long, std::vector<std::array<double, 7>>> byTs;
        while (std::getline(in, line)) {
            std::stringstream ss(line); std::string c; std::vector<double> v; long long ts = 0; int i = 0;
            while (std::getline(ss, c, ',')) { if (i++ == 0) ts = std::stoll(c); else v.push_back(std::stod(c)); }
            byTs[ts].push_back({ v[0], v[1], v[2], v[3], v[4], v[5], v[6] });
        }
        for (auto& [ts, rows] : byTs) {
            putt::Detector d; bool got = false; putt::Putt p; putt::Trace tr; bool hasTr = false;
            d.onPutt = [&](const putt::Putt& x) { got = true; p = x; };
            for (auto& r : rows) { d.feedAccel(r[1], r[2], r[3]); d.feedGyro(r[0], r[4], r[5], r[6]); }
            auto& r = rows.back();
            for (int i = 1; i <= 20; i++) d.feedGyro(r[0] + i * 0.01, r[4], r[5], r[6]);
            if (got) hasTr = d.trace(tr);
            if (!got) { printf("%lld -\n", ts); continue; }
            printf("%lld %.2f %.2f %.1f %d %d %d %.2f trace=%d pts top=%d imp=%d\n", ts, p.faceDeg, p.tempo, p.backDeg, p.backMs, p.downMs,
                   p.shock ? 1 : 0, p.pathRaw, hasTr ? (int)tr.along.size() : 0, tr.top, tr.impact);
        }
    }
}
