#pragma once
#include "sync.hpp"

// Only --test and --test-sync use this fixture. The latter lets the Android
// test process exchange synthetic API responses with the desktop binary.
namespace calendarSync {
inline QByteArray descriptionValue(bool registered=false) {
    QByteArray data("ODR1");
    QDataStream out(&data,QIODevice::Append);
    out << quint8(1) << quint32(1) << quint16(20);
    out.writeRawData("app.itsmesamey.mycal",20);
    out << quint16(4);
    out.writeRawData("test",4);
    out << quint8(1);
    out.writeRawData(QByteArray(32,'s').constData(),32);
    out << quint8(8);
    out.writeRawData("mycal-v1",8);
    out << quint8(registered);
    if (registered) {
        out.writeRawData(QByteArray(32,'k').constData(),32);
        out << quint16(3);
        out.writeRawData("rev",3);
    }
    return data;
}

struct Fixture {
    QJsonObject &values;
    QString account = QString(64,'c'), device = QString(64,'b');
    int puts = 0, registrations = 0, reads = 0;
    std::optional<OwnerResource> description = OwnerResource::decode(descriptionValue());
    auto describeOwnerResource() const { return description; }
    bool uncertain = false;

    QStringList devices() const { return {QString(64,'a'),QString(64,'b')}; }
    void prepare() { ++registrations; }
    std::optional<QByteArray> get(const QString &key) {
        ++reads;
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
    // The legacy provider would happily accept prepare and put under an
    // unrelated identity. No resource access or owner pin may occur.
    for (bool registered : {false,true}) {
        const auto value=descriptionValue(registered);
        constexpr int namespaceOffset=11+20, bindingOffset=namespaceOffset+2+4, resourceOffset=bindingOffset+1+32;
        if (!OwnerResource::decode(value) || OwnerResource::decode(value+"x")) return false;
        auto supported=value;
        supported[8]=31;
        if (!OwnerResource::decode(supported)) return false;
        for (int index : {5,8}) {
            auto unknown=value;
            unknown[index]=char(unknown[index] | 32);
            if (OwnerResource::decode(unknown)) return false;
        }
        for (const auto &name : {QByteArray(), QByteArray("bad/namespace"),QByteArray("a b"),
                                  QByteArray(1,char(0xff)),QByteArray(129,'x')}) {
            auto malformed=value.left(namespaceOffset)+char(0)+char(name.size())+name+value.mid(bindingOffset);
            if (OwnerResource::decode(malformed)) return false;
        }
        if (!OwnerResource::decode(value.left(namespaceOffset)+char(0)+char(128)+QByteArray(124,'Z')+"._:-"+value.mid(bindingOffset)))
            return false;
        for (int size : {0,31,33}) {
            auto badBinding=value.left(bindingOffset)+char(size==0 ? 0 : 1)+QByteArray(size,'s')+value.mid(resourceOffset);
            if (OwnerResource::decode(badBinding)) return false;
        }
        auto badTag=value;
        badTag[bindingOffset]=2;
        if (OwnerResource::decode(badTag)) return false;
        if (registered) {
            auto prefix=value.left(value.size()-5);
            if (OwnerResource::decode(prefix+QByteArray(2,0)) ||
                !OwnerResource::decode(prefix+QByteArray::fromHex("0100")+QByteArray(256,'r')) ||
                OwnerResource::decode(prefix+QByteArray::fromHex("0001c3"))) return false;
            auto invalid=value;
            invalid.back()=char(0xff);
            if (OwnerResource::decode(invalid)) return false;
            invalid=value.left(value.size()-5)+QByteArray::fromHex("0101")+QByteArray(257,'r');
            if (OwnerResource::decode(invalid)) return false;
        }
        for (int n=0; n<value.size(); ++n)
            if (OwnerResource::decode(value.left(n))) return false;
        for (int index : {0,4,8,11,namespaceOffset,bindingOffset,resourceOffset,resourceOffset+1}) {
            auto corrupt=value;
            corrupt[index]=char(corrupt[index]^1);
            if (OwnerResource::decode(corrupt)) return false;
        }
    }
    const auto expected = a.description;
    const auto digest=QByteArray(32,'s');
    const auto pendingNames = source.winners();
    for (const auto &evidence : QList<std::optional<OwnerResource>>{
             std::nullopt, OwnerResource{"linux-only","mycal-v1",1,1,digest},
             OwnerResource{"app.itsmesamey.mycal","mycal-v1",1,0,digest},
             OwnerResource{"app.itsmesamey.mycal","other",1,1,digest},
             OwnerResource{"app.itsmesamey.mycal","mycal-v1",0,1,digest},
             OwnerResource{"app.itsmesamey.mycal","mycal-v1",1,33,digest},
             OwnerResource{"app.itsmesamey.mycal","mycal-v1",1,1,{}}}) {
        a.description=evidence;
        try { exchange(a,android); return false; } catch (const std::runtime_error &) {}
        if (a.registrations || a.puts || a.reads || !values.isEmpty() ||
            prefs.contains("mySyncOwner") || EventStore(android).winners()!=pendingNames) return false;
    }
    a.description=expected;
    a.uncertain = true;
    try { exchange(a,android); return false; } catch (const std::runtime_error &) {}
    a.uncertain = false;
    exchange(a,android);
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
