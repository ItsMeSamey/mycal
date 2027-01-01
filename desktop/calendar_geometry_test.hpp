#pragma once
#include "calendar_geometry.hpp"
#include <numeric>

inline bool testCalendarGeometry() {
    using namespace calendarGeometry;
    int tested=0;
    for(int viewport:{320,640,1080,1440,2560})
        for(double zoom:{1.,1.25,3.5,7.})
            for(int busy=0;busy<7;++busy) {
                std::array<int,7> demands{};
                demands[busy]=1200;
                const auto widths=dayWidths(viewport,24,zoom,demands);
                if(std::accumulate(widths.begin(),widths.end(),0)!=std::lround(viewport*zoom)) return false;
                if(*std::min_element(widths.begin(),widths.end())<24) return false;
                if(widths[busy]<widths[(busy+1)%7]) return false;
                ++tested;
            }
    HorizontalScale scale;
    scale.begin(true,7.);
    scale.advance(1./7.);
    if(!scale.weekly || std::abs(scale.width()-1.)>1e-8 || scale.progress>1e-8) return false;
    scale.advance(.85);
    if(!scale.weekly || scale.progress<=0 || scale.progress>=1) return false;
    scale.advance(.8);
    if(scale.weekly || scale.progress!=1.) return false;
    scale.advance(1.1);
    if(scale.weekly) return false;
    scale.advance(1.45);
    if(!scale.weekly || scale.width()<=1.) return false;
    return tested==140;
}
