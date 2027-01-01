#pragma once
#include <algorithm>
#include <array>
#include <cmath>

namespace calendarGeometry {

inline std::array<int,7> dayWidths(int viewport,int minimum,double factor,
                                   const std::array<int,7> &demands) {
    const int total=std::max(7*minimum,int(std::lround(viewport*factor)));
    const int remaining=total-7*minimum;
    std::array<int,7> wanted{},result{};
    int sum=0;
    for(int c=0;c<7;++c) {wanted[c]=std::max(0,demands[c]-minimum); sum+=wanted[c];}
    const int budget=std::min(remaining,sum), free=remaining-budget;
    int used=0;
    for(int c=0;c<7;++c) {
        const int extra=sum ? (c==6 ? budget-used : int(1LL*budget*wanted[c]/sum)) : 0;
        used+=extra;
        result[c]=minimum+extra+free/7+(c<free%7?1:0);
    }
    return result;
}

class HorizontalScale {
    double coordinate=-.30;
public:
    bool weekly=false, previewWeek=true;
    double progress=0;
    void begin(bool week,double width) {
        weekly=week;
        previewWeek=!week;
        coordinate=week ? std::log(std::clamp(width,1.,7.)) : -.30;
        progress=0;
    }
    double width() const {return std::exp(std::max(0.,coordinate));}
    void advance(double factor) {
        if(!std::isfinite(factor) || factor<=0) return;
        coordinate=std::clamp(coordinate+std::log(factor),-.65,std::log(7.));
        previewWeek=!weekly;
        if(weekly) {
            progress=std::clamp(-coordinate/.30,0.,1.);
            if(coordinate<=-.30) weekly=false;
        } else {
            progress=std::clamp((coordinate+.30)/.35,0.,1.);
            if(coordinate>=.05) weekly=true;
        }
    }
};
}
