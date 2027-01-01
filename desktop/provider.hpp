#pragma once

#include "sync.hpp"
#include "../mysync/clients/desktop/mysync.h"
#include <QLibrary>
#include <QStringList>
#include <memory>
#include <optional>
#include <stdexcept>

namespace calendarSync {

// The installed provider authenticates this executable. Never submit an app ID
// or use a second transport if its library or the expected ABI is unavailable.
class Provider {
    QLibrary lib{"libmysync.so.1"};
    template<class T> T symbol(const char *name) {
        auto fn = lib.resolve(name);
        if (!fn) throw std::runtime_error("MySync library unavailable");
        return reinterpret_cast<T>(fn);
    }
#define MYCAL_API(fn) decltype(&mysync_v1_##fn) fn = symbol<decltype(&mysync_v1_##fn)>("mysync_v1_" #fn)
    MYCAL_API(abi_version);
    MYCAL_API(client_open);
    MYCAL_API(client_free);
    MYCAL_API(resource_register);
    MYCAL_API(resource_get);
    MYCAL_API(resource_put);
    MYCAL_API(roster);
    MYCAL_API(roster_len);
    MYCAL_API(roster_id);
    MYCAL_API(roster_free);
    MYCAL_API(buffer_data);
    MYCAL_API(buffer_len);
    MYCAL_API(buffer_free);
#undef MYCAL_API
    std::unique_ptr<mysync_client, decltype(client_free)> client{nullptr,client_free};
    static mysync_slice slice(const QByteArray &s) {
        return {s.isEmpty() ? nullptr : reinterpret_cast<const uint8_t*>(s.constData()),size_t(s.size())};
    }
    static QString id(const uint8_t *bytes) {
        return QString::fromLatin1(reinterpret_cast<const char*>(bytes),64);
    }
    static void check(mysync_status result) {
        if (result != MYSYNC_OK) throw std::runtime_error("MySync unavailable or access changed");
    }
    const QByteArray resource = "mycal-v1";
public:
    QString account, device;
    Provider() {
        if (abi_version() != 1) throw std::runtime_error("Incompatible MySync library");
        mysync_identity identity{};
        mysync_client *raw = nullptr;
        check(client_open(nullptr,&raw,&identity));
        client.reset(raw);
        account = id(identity.account);
        device = id(identity.device);
    }

    QStringList devices() {
        mysync_roster *raw = nullptr;
        check(roster(client.get(),nullptr,&raw));
        std::unique_ptr<mysync_roster,decltype(roster_free)> owner(raw,roster_free);
        QStringList ids;
        for (size_t i=0; i<roster_len(raw); ++i) {
            uint8_t bytes[64];
            check(roster_id(raw,i,bytes));
            ids.append(id(bytes));
        }
        return ids;
    }

    std::optional<OwnerResource> describeOwnerResource() {
        // Proposed optional ABI. Require an actual live response on this client
        // even if the installed library exports the new symbol.
        using Describe = mysync_status (*)(const mysync_client *, mysync_cancel *,
                                            mysync_slice, mysync_buffer **);
        auto describe = symbol<Describe>("mysync_v1_resource_describe");
        mysync_buffer *raw=nullptr;
        check(describe(client.get(),nullptr,slice(resource),&raw));
        std::unique_ptr<mysync_buffer,decltype(buffer_free)> owner(raw,buffer_free);
        if (!raw || buffer_len(raw)>size_t(OwnerResource::maxFrame) || !buffer_data(raw)) return {};
        return OwnerResource::decode(QByteArray(reinterpret_cast<const char*>(buffer_data(raw)),
                                                qsizetype(buffer_len(raw))));
    }

    void prepare() {
        check(resource_register(client.get(),nullptr,slice(resource),slice("MyCal")));
    }

    std::optional<QByteArray> get(const QString &key) {
        mysync_buffer *raw = nullptr;
        auto status = resource_get(client.get(),nullptr,slice(resource),slice(key.toUtf8()),&raw);
        if (status == MYSYNC_ABSENT) return {};
        check(status);
        std::unique_ptr<mysync_buffer,decltype(buffer_free)> owner(raw,buffer_free);
        return QByteArray(reinterpret_cast<const char*>(buffer_data(raw)),qsizetype(buffer_len(raw)));
    }

    void put(const QString &key, const QByteArray &value) {
        check(resource_put(client.get(),nullptr,slice(resource),slice(key.toUtf8()),slice(value)));
    }
};
}
