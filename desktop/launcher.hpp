#pragma once
#include <QIcon>
#include <QPainter>

// Same logical artwork as mycal.svg, including on systems without the Qt SVG plugin.
inline QIcon calendarIcon() {
    QIcon icon;
    for (int size : {16, 20, 24, 32, 48, 64, 128, 256, 512}) {
        QPixmap image(size, size);
        image.fill(Qt::transparent);
        QPainter p(&image);
        p.scale(size / 64., size / 64.);
        p.setRenderHint(QPainter::Antialiasing);
        QLinearGradient page(0, 11, 0, 57);
        page.setColorAt(0, QColor("#a5d3f6"));
        page.setColorAt(1, QColor("#559ad4"));
        const QColor ink("#245b91");
        p.fillRect(6, 11, 52, 46, page);
        p.fillRect(6, 21, 52, 4, ink);
        for (int x : {16, 42}) p.fillRect(x, 5, 6, 12, ink);
        for (int x : {13, 28, 43})
            for (int y : {31, 44}) p.fillRect(x, y, 8, 7, ink);
        p.end();
        icon.addPixmap(image);
    }
    return icon;
}
