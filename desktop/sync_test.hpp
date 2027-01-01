#pragma once
#include "sync.hpp"

// Only --test and --test-sync use this fixture. The latter lets the Android
// test process exchange synthetic API responses with the desktop binary.
namespace calendarSync {
struct Fixture {
    QJsonObject &values;
    QString account = QString(64,'c'), device = QString(64,'b');
    int puts = 0, registrations = 0;
    bool uncertain = false;

    QStringList devices() const { return {QString(64,'a'),QString(64,'b')}; }
    void prepare() { ++registrations; }
    std::optional<QByteArray> get(const QString &key) {
        if (!values.contains(key)) return {};
        return values.value(key).toString().toUtf8();
    }
    void put(const QString &key, const QByteArray &data) {
        values.insert(key,QString::fromUtf8(data));
        ++puts;
        if (uncertain) throw std::runtime_error("Simulated unknown result");
    }
};

inline void exchange(Fixture &api, const QString &path) {
    if (!QDir().mkpath(path)) throw std::runtime_error("Cannot create test calendar");
    QSettings prefs(path+"/settings.ini",QSettings::IniFormat);
    apply(prefs,reconcile(api,path,preference(prefs)));
    prefs.sync();
}

inline bool testSync(const QString &path, const QJsonObject &sample) {
    const auto desktop = path+"/desktop", android = path+"/android";
    QJsonObject values;
    Fixture a{values}, b=a;
    a.device = QString(64,'a');
    EventStore source(android), dest(desktop);
    source.save(sample);
    QSettings prefs(android+"/settings.ini",QSettings::IniFormat);
    prefs.setValue("week",true);
    a.uncertain = true;
    try { exchange(a,android); return false; } catch (const std::runtime_error &) {}
    a.uncertain = false;
    exchange(a,android);
    if (a.puts!=2 || !preference(prefs).startsWith(QString(15,'0'))) return false;
    exchange(b,desktop);
    exchange(b,desktop);
    QSettings fresh(desktop+"/settings.ini",QSettings::IniFormat);
    if (b.puts!=1 || !dest.reload() || source.events()!=dest.events() || !fresh.value("week").toBool()) return false;
    choose(fresh,false);
    exchange(b,desktop);
    exchange(a,android);
    if (prefs.value("week").toBool()) return false;
    auto wrong=b;
    wrong.account=QString(64,'d');
    try { exchange(wrong,desktop); return false; } catch (const std::runtime_error &) {}
    if (wrong.registrations!=b.registrations) return false;
    auto pending=source.winners().first();
    pending.replace(0,36,QUuid::createUuid().toString(QUuid::WithoutBraces));
    a.put("head/"+a.device,Head{{pending},{}}.encode());
    try { exchange(b,desktop); return false; } catch (const std::runtime_error &) {}
    a.put("event/"+pending,"{}");
    try { exchange(b,desktop); return false; } catch (const std::runtime_error &) {}
    return b.puts==2 && EventStore(desktop).events()==source.events();
}
}
