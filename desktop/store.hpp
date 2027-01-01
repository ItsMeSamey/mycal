#pragma once

#include "recurrence.hpp"
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QHash>
#include <QJsonDocument>
#include <QJsonObject>
#include <QList>
#include <QSaveFile>
#include <QSet>
#include <QUuid>
#include <algorithm>
#include <stdexcept>

class EventStore {
    struct Revision {
        QJsonObject event;
        QString name;
    };
    QDir local;
    QHash<QString, Revision> latest;
    QSet<QString> seen;

    static QString uuid() { return QUuid::createUuid().toString(QUuid::WithoutBraces); }

    static bool valid(const QJsonObject &e, const QString &name) {
        const auto id = e.value("id").toString();
        const auto updated = e.value("updated").toInteger(-1);
        const auto start = e.value("start").toInteger(-62135596800001LL);
        const auto end = e.value("end").toInteger(-62135596800001LL);
        const auto reminder = e.value("reminder").toInteger(-2);
        const auto color = e.value("color").toInteger(-1);
        const auto title = e.value("title").toString();
        const auto nonce = name.right(42).left(36);
        return e.size() == 9 + e.contains("repeat") + e.contains("until") && validRecurrence(e)
            && QUuid(id).toString(QUuid::WithoutBraces) == id
            && QUuid(nonce).toString(QUuid::WithoutBraces) == nonce
            && name == id + "_" + QString::number(updated) + "_" + nonce + ".mycal"
            && updated >= 0 && updated <= 253402300799999LL
            && start >= -62135596800000LL && start < end && end <= 253402300799999LL
            && reminder >= -1 && reminder <= 10080 && color >= 0 && color < 5
            && e.value("deleted").isBool() && e.value("title").isString()
            && (e.value("deleted").toBool() || !title.trimmed().isEmpty())
            && title.toUcs4().size() <= 160 && e.value("notes").isString()
            && e.value("notes").toString().toUcs4().size() <= 4096;
    }

    static QByteArray read(const QString &path) {
        QFile file(path);
        if (QFileInfo(path).isSymLink() || !file.open(QIODevice::ReadOnly))
            throw std::runtime_error(("Cannot read " + path).toStdString());
        auto data = file.read(98305);
        if (file.error() != QFileDevice::NoError)
            throw std::runtime_error(file.errorString().toStdString());
        return data;
    }

    static void publish(const QString &path, const QByteArray &data) {
        if (QFileInfo::exists(path) || QFileInfo(path).isSymLink())
            throw std::runtime_error(("Revision already exists: " + path).toStdString());
        QSaveFile file(path);
        if (!file.open(QIODevice::WriteOnly) || file.write(data) != data.size() || !file.commit())
            throw std::runtime_error(file.errorString().toStdString());
    }

    bool remember(const QJsonObject &e, const QString &name) {
        seen.insert(name);
        auto &old = latest[e.value("id").toString()];
        auto updated = e.value("updated").toInteger();
        auto previous = old.event.value("updated").toInteger(-1);
        if (std::tie(updated, name) <= std::tie(previous, old.name)) return false;
        old = {e, name};
        return true;
    }

    static QJsonObject decode(const QString &name, const QByteArray &data) {
        if (data.size() > 98304 || QString::fromUtf8(data).toUtf8() != data || QString::fromUtf8(data).size() > 32768) return {};
        auto event = QJsonDocument::fromJson(data).object();
        return valid(event, name) ? event : QJsonObject{};
    }

public:
    explicit EventStore(QString path) : local(path) {
        if (path.isEmpty() || !local.mkpath("."))
            throw std::runtime_error(("Cannot create calendar directory " + path).toStdString());
        reload();
    }

    void save(QJsonObject event) {
        auto id = event.value("id").toString();
        if (id.isEmpty()) id = uuid();
        auto previous = latest.value(id).event.value("updated").toInteger();
        auto updated = std::max(QDateTime::currentMSecsSinceEpoch(), previous + 1);
        event.insert("id", id);
        event.insert("updated", updated);
        const auto name = id + "_" + QString::number(updated) + "_" + uuid() + ".mycal";
        if (!valid(event, name)) throw std::runtime_error("Invalid calendar event");
        publish(local.filePath(name), QJsonDocument(event).toJson(QJsonDocument::Compact));
        remember(event, name);
    }

    bool reload() {
        if (!local.exists() || !local.isReadable())
            throw std::runtime_error(("Cannot access " + local.absolutePath()).toStdString());
        bool changed = false;
        for (const auto &name : local.entryList({"*.mycal"}, QDir::Files | QDir::NoSymLinks, QDir::Unsorted)) {
            if (seen.contains(name)) continue;
            auto event = decode(name, read(local.filePath(name)));
            if (!event.isEmpty()) changed |= remember(event, name);
        }
        return changed;
    }

    bool contains(const QString &name) const { return seen.contains(name); }

    void importRevision(const QString &name, const QByteArray &data) {
        auto event = decode(name, data);
        if (event.isEmpty()) throw std::runtime_error("Invalid MyCal revision");
        publish(local.filePath(name), data);
        remember(event, name);
    }

    QStringList winners() const {
        QStringList names;
        for (const auto &r : latest) names.append(r.name); // Also retain tombstones.
        names.sort();
        return names;
    }

    QByteArray revision(const QString &name) const {
        if (!seen.contains(name)) throw std::runtime_error("Unknown MyCal revision");
        auto data = read(local.filePath(name));
        if (decode(name, data).isEmpty()) throw std::runtime_error("Invalid local MyCal revision");
        return data;
    }

    QJsonObject series(const QJsonObject &occurrence) const {
        const auto id = occurrence.value("id").toString();
        if (id.isEmpty()) return occurrence;
        const auto original = latest.value(id).event;
        return original.value("deleted").toBool() ? QJsonObject{} : original;
    }

    QList<QJsonObject> events() const {
        QList<QJsonObject> result;
        for (const auto &r : latest)
            if (!r.event.value("deleted").toBool()) result.append(r.event);
        sortEvents(result);
        return result;
    }
};
