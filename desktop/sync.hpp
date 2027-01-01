#pragma once

#include "store.hpp"
#include <QJsonArray>
#include <QLockFile>
#include <QRegularExpression>
#include <QSettings>
#include <atomic>
#include <QDataStream>
#include <QStringDecoder>
#include <optional>

namespace calendarSync {
inline const QString uuidPattern = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

inline QString stamp(bool week, qint64 time) {
    return QString("%1_%2_%3").arg(time,15,10,QChar('0'))
        .arg(QUuid::createUuid().toString(QUuid::WithoutBraces)).arg(week ? 1 : 0);
}

inline QString preference(QSettings &prefs) {
    if (!prefs.contains("weekRevision") && prefs.contains("week"))
        prefs.setValue("weekRevision", stamp(prefs.value("week").toBool(),0));
    return prefs.value("weekRevision").toString();
}

inline bool apply(QSettings &prefs, const QString &revision) {
    if (revision <= preference(prefs)) return false;
    prefs.setValue("weekRevision",revision);
    prefs.setValue("week",revision.endsWith('1'));
    return true;
}

inline void choose(QSettings &prefs, bool week) {
    auto previous = preference(prefs).left(15).toLongLong();
    apply(prefs,stamp(week,std::max(QDateTime::currentMSecsSinceEpoch(),previous+1)));
}

// DescribeOwnerResourceV1 returns an ODR1 Value, never a user-writable KV.
struct OwnerResource {
    static constexpr qsizetype maxFrame = 768;
    static constexpr char ownerFamily[] = "app.itsmesamey.mycal";
    QByteArray family, resource;
    quint8 scope;
    quint32 capabilities;
    QByteArray bindingSha256;
    bool matches() const {
        return scope==1 && (capabilities & 1u) && !(capabilities & ~31u)
            && bindingSha256.size()==32 && family==ownerFamily && resource=="mycal-v1";
    }

    static std::optional<OwnerResource> decode(const QByteArray &value) {
        if (value.size()>maxFrame) return {};
        QDataStream stream(value); // ORE big-endian integers
        auto read = [&](int n) {
            QByteArray bytes(n,char(0));
            if (stream.readRawData(bytes.data(),n)!=n) stream.setStatus(QDataStream::ReadPastEnd);
            return bytes;
        };
        if (read(4)!="ODR1") return {};
        OwnerResource result{};
        quint16 length=0;
        quint8 binding=0, size=0, registered=0;
        stream >> result.scope >> result.capabilities >> length;
        if (length!=sizeof(ownerFamily)-1) return {};
        result.family=read(length);
        stream >> length;
        if (length==0 || length>128) return {};
        for (char c : read(length)) {
            if (!(('a'<=c && c<='z') || ('A'<=c && c<='Z') || ('0'<=c && c<='9')
                  || c=='.' || c=='_' || c==':' || c=='-')) return {};
        }
        stream >> binding;
        if (binding!=1) return {};
        result.bindingSha256=read(32);
        stream >> size;
        if (size!=8) return {};
        result.resource=read(size);
        stream >> registered;
        if (registered>1) return {};
        if (registered) {
            read(32);
            stream >> length;
            if (!length || length>256) return {};
            QStringDecoder utf8(QStringDecoder::Utf8,QStringConverter::Flag::Stateless);
            const QString revision=utf8.decode(read(length));
            if (utf8.hasError()) return {};
        }
        if (stream.status()!=QDataStream::Ok || !stream.atEnd() || !result.matches()) return {};
        return result;
    }
};

struct Head {
    QStringList events;
    QString week;

    static void validateWeek(const QString &value) {
        static const QRegularExpression pattern("\\A[0-9]{15}_" + uuidPattern + "_[01]\\z");
        if (!value.isEmpty() && (!pattern.match(value).hasMatch() || value.left(15).toLongLong()>253402300799999LL))
            throw std::runtime_error("Invalid MyCal view");
    }

    static Head parse(const QByteArray &data) {
        static const QRegularExpression pattern("\\A"+uuidPattern+"_[0-9]{1,15}_"+uuidPattern+"\\.mycal\\z");
        const auto obj = QJsonDocument::fromJson(data).object();
        if (obj.size()!=2 || !obj["week"].isString() || !obj["events"].isArray())
            throw std::runtime_error("Invalid MyCal index");
        Head head{{},obj["week"].toString()};
        validateWeek(head.week);
        const auto names = obj["events"].toArray();
        for (const auto &item : names) {
            auto name = item.toString();
            if (!pattern.match(name).hasMatch() || (!head.events.isEmpty() && name<=head.events.last()))
                throw std::runtime_error("Invalid MyCal revision name");
            head.events.append(name);
        }
        return head;
    }

    QByteArray encode() const {
        return QJsonDocument(QJsonObject{{"events",QJsonArray::fromStringList(events)},{"week",week}})
            .toJson(QJsonDocument::Compact);
    }
};

// One writer for each device head. Every new pass reads the current indexes
// and checks unreferenced local revisions before issuing a possibly repeated put.
template<class Api>
QString reconcile(Api &api, const QString &path, QString week, const std::atomic_bool &stopping = false) {
    auto check = [&] {
        if (stopping.load()) throw std::runtime_error("MyCal closing");
    };
    QLockFile lock(path+"/mysync.lock");
    if (!lock.tryLock()) throw std::runtime_error("MyCal sync already active");
    static const QRegularExpression id("\\A[0-9a-f]{64}\\z");
    if (!id.match(api.account).hasMatch() || !id.match(api.device).hasMatch())
        throw std::runtime_error("Invalid MySync identity");
    QSettings prefs(path+"/settings.ini",QSettings::IniFormat);
    prefs.sync();
    const auto owner = api.account + "/" + api.device;
    if (prefs.contains("mySyncOwner") && prefs.value("mySyncOwner").toString()!=owner)
        throw std::runtime_error("MySync account or device changed");
    check();
    const auto description = api.describeOwnerResource();
    if (!description || !description->matches())
        throw std::runtime_error("MySync does not verify this calendar family");
    if (!prefs.contains("mySyncOwner")) {
        prefs.setValue("mySyncOwner",owner);
        prefs.sync();
    }
    if (prefs.status()!=QSettings::NoError) throw std::runtime_error("Cannot save MySync owner");
    Head::validateWeek(week);
    check();
    api.prepare();
    const auto devices = api.devices();
    if (devices.count(api.device)!=1) throw std::runtime_error("Missing local MySync device");
    QSet<QString> known;
    Head mine;
    for (const auto &device : devices) {
        check();
        if (!id.match(device).hasMatch()) throw std::runtime_error("Invalid MySync device");
        auto bytes = api.get("head/"+device);
        if (!bytes) continue;
        auto head = Head::parse(*bytes);
        if (device==api.device) mine = head;
        week = std::max(week,head.week);
        for (const auto &name : head.events) known.insert(name);
    }
    EventStore store(path);
    for (const auto &name : known) {
        if (store.contains(name)) continue;
        check();
        auto bytes = api.get("event/"+name);
        if (!bytes) throw std::runtime_error("Waiting for MyCal revision");
        store.importRevision(name,*bytes);
    }
    auto winners = store.winners();
    for (const auto &name : winners) {
        if (known.contains(name)) continue;
        check();
        auto key = "event/"+name;
        auto bytes = api.get(key);
        auto local = store.revision(name);
        if (bytes && *bytes!=local) throw std::runtime_error("MyCal revision conflict");
        check();
        if (!bytes) api.put(key,local);
    }
    check();
    if (mine.events!=winners || mine.week!=week)
        api.put("head/"+api.device,Head{winners,week}.encode());
    return week;
}
}
