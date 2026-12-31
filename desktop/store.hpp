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

    bool scan(const QDir &dir, bool shared) {
        if (!dir.exists() || !dir.isReadable())
            throw std::runtime_error(("Cannot access " + dir.absolutePath()).toStdString());
        bool changed = false;
        QSet<QString> present;
        for (const auto &name : dir.entryList({"*.mycal"}, QDir::Files | QDir::NoSymLinks, QDir::Unsorted)) {
            present.insert(name);
            if (seen.contains(name)) continue;
            auto data = read(dir.filePath(name));
            if (data.size() > 98304 || QString::fromUtf8(data).size() > 32768) continue;
            auto event = QJsonDocument::fromJson(data).object();
            if (!valid(event, name)) continue;
            if (shared) publish(local.filePath(name), data);
            changed |= remember(event, name);
        }
        if (shared) {
            for (const auto &name : seen) {
                if (!present.contains(name))
                    publish(dir.filePath(name), read(local.filePath(name)));
            }
        }
        return changed;
    }

public:
    explicit EventStore(QString path) : local(path) {
        if (path.isEmpty() || !local.mkpath("."))
            throw std::runtime_error(("Cannot create calendar directory " + path).toStdString());
        sync();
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

    bool sync(QString folder = {}) {
        bool changed = scan(local, false);
        if (!folder.isEmpty()) changed |= scan(QDir(folder), true);
        return changed;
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
