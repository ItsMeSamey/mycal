#pragma once

#include <QDateTime>
#include <QJsonObject>
#include <QList>
#include <algorithm>
#include <tuple>

inline bool validRecurrence(const QJsonObject &event) {
    const auto rule = event.value("repeat");
    if (rule.isUndefined()) return !event.contains("until");
    if (rule != "daily" && rule != "weekly" && rule != "monthly" && rule != "yearly") return false;
    if (!event.contains("until")) return true;
    const auto text = event.value("until").toString();
    const auto date = QDate::fromString(text, Qt::ISODate);
    return date.isValid() && date.toString(Qt::ISODate) == text;
}

inline void sortEvents(QList<QJsonObject> &events) {
    auto key = [](const QJsonObject &e) {
        return std::make_tuple(e.value("start").toInteger(), e.value("title").toString(), e.value("id").toString());
    };
    std::sort(events.begin(), events.end(), [&](const auto &a, const auto &b) { return key(a) < key(b); });
}

// Expand by local calendar dates, retaining the exact elapsed duration of the series.
inline QList<QJsonObject> expandEvents(const QList<QJsonObject> &events, QDate from, QDate through) {
    QList<QJsonObject> result;
    if (!from.isValid() || !through.isValid() || through < from) return result;
    const auto lower = QDateTime(from, QTime(0, 0)).toMSecsSinceEpoch();
    const auto upper = QDateTime(through.addDays(1), QTime(0, 0)).toMSecsSinceEpoch();
    for (const auto &e : events) {
        const auto start = e.value("start").toInteger();
        const auto end = e.value("end").toInteger();
        if (e.value("deleted").toBool() || start >= upper || end <= start) continue;
        const auto rule = e.value("repeat").toString();
        if (rule.isEmpty()) {
            if (end > lower) result.append(e);
            continue;
        }

        const auto origin = QDateTime::fromMSecsSinceEpoch(start);
        const auto base = origin.date();
        const auto duration = end - start;
        const auto last = e.contains("until")
            ? std::min(through, QDate::fromString(e.value("until").toString(), Qt::ISODate)) : through;
        // Jump to the first candidate that could overlap the window, including overnight events.
        const auto first = std::max(base, QDateTime::fromMSecsSinceEpoch(lower - duration).date());
        if (first > last) continue;
        const bool byMonth = rule == "monthly" || rule == "yearly";
        const int step = byMonth ? (rule == "yearly" ? 12 : 1) : (rule == "weekly" ? 7 : 1);
        const int span = byMonth ? (first.year() - base.year()) * 12 + first.month() - base.month()
                                 : int(base.daysTo(first));
        for (int delta = span / step * step; ; delta += step) {
            const auto day = byMonth ? base.addMonths(delta) : base.addDays(delta);
            if (!day.isValid() || day.year() > 9999 || day > last) break;
            if (byMonth && day.day() != base.day()) continue; // Qt clamps Feb 31 to Feb 28.
            const auto at = delta == 0 ? origin : QDateTime(day, origin.time());
            if (!at.isValid() || at.date() != day) continue;
            const auto ms = at.toMSecsSinceEpoch();
            if (ms + duration > 253402300799999LL) break;
            if (ms >= upper || ms + duration <= lower) continue;
            auto occurrence = e;
            occurrence.insert("start", ms);
            occurrence.insert("end", ms + duration);
            result.append(occurrence);
        }
    }
    sortEvents(result);
    return result;
}
