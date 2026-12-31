#pragma once

#include <smallthingz/widgets.hpp>
#include <QComboBox>
#include <QDateTimeEdit>
#include <QDialog>
#include <QDialogButtonBox>
#include <QJsonObject>
#include <QLabel>
#include <QLineEdit>
#include <QMessageBox>
#include <QPlainTextEdit>
#include <QPushButton>
#include <QShortcut>
#include <QSpinBox>
#include <QVBoxLayout>
#include <optional>

inline std::optional<QJsonObject> editEvent(QWidget *parent, QJsonObject event)
{
    QDialog dialog(parent);
    const bool creating = event.value("id").toString().isEmpty();
    dialog.setWindowTitle(creating ? "New event" : "Edit event");
    auto *layout = new QVBoxLayout(&dialog);
    auto *form = new smallthingz::FormRows(dialog, nullptr);
    form->setFieldGrowthPolicy(QFormLayout::AllNonFixedFieldsGrow);
    form->setRowWrapPolicy(QFormLayout::WrapLongRows);
    layout->addLayout(form);

    auto *title = new QLineEdit(event.value("title").toString());
    title->setPlaceholderText("Event title");
    title->setClearButtonEnabled(true);
    form->addRow("&Title", title);

    auto dateField = [&](const QString &label, qint64 value) {
        auto *field = new QDateTimeEdit;
        field->setMinimumDate(QDate(1, 1, 1));
        field->setCalendarPopup(true);
        field->setDisplayFormat("ddd, d MMM yyyy   HH:mm");
        field->setDateTime(QDateTime::fromMSecsSinceEpoch(value));
        form->addRow(label, field);
        return field;
    };
    auto nextHour = QDateTime::currentDateTime().addSecs(3600);
    nextHour.setTime(QTime(nextHour.time().hour(), 0));
    auto *start = dateField("&Start", event.value("start").toInteger(nextHour.toMSecsSinceEpoch()));
    auto *end = dateField("&End", event.value("end").toInteger(start->dateTime().addSecs(3600).toMSecsSinceEpoch()));
    qint64 duration = start->dateTime().msecsTo(end->dateTime());
    QObject::connect(start, &QDateTimeEdit::dateTimeChanged, &dialog, [&](const QDateTime &time) {
        end->setDateTime(time.addMSecs(duration));
    });
    QObject::connect(end, &QDateTimeEdit::dateTimeChanged, &dialog, [&](const QDateTime &time) {
        const auto delta = start->dateTime().msecsTo(time);
        if (delta > 0) duration = delta;
    });

    auto *reminders = new QHBoxLayout;
    auto *reminder = new QComboBox;
    reminder->addItem("None", -1);
    reminder->addItem("At start", 0);
    for (int minutes : {5, 10, 15, 30})
        reminder->addItem(QString("%1 minutes before").arg(minutes), minutes);
    reminder->addItem("1 hour before", 60);
    reminder->addItem("1 day before", 1440);
    reminder->addItem("Custom");
    auto *offset = new QSpinBox;
    offset->setAccessibleName("Minutes before the event");
    offset->setRange(1, 10080);
    offset->setSuffix(" min");
    const auto minutes = event.value("reminder").toInt(10);
    offset->setValue(minutes);
    const int index = reminder->findData(minutes);
    reminder->setCurrentIndex(index < 0 ? reminder->count() - 1 : index);
    QObject::connect(reminder, &QComboBox::currentIndexChanged, &dialog, [=] {
        offset->setVisible(!reminder->currentData().isValid());
    });
    reminders->addWidget(reminder, 1);
    reminders->addWidget(offset);
    auto *remindLabel = new QLabel("&Remind me");
    remindLabel->setBuddy(reminder);
    form->addRow(remindLabel, reminders);
    offset->setVisible(index < 0);

    auto *color = new QComboBox;
    color->addItems({"Blue", "Lavender", "Mint", "Rose", "Amber"});
    color->setCurrentIndex(event.value("color").toInt());
    form->addRow("&Color", color);
    auto *notes = new QPlainTextEdit;
    notes->setPlainText(event.value("notes").toString());
    notes->setMinimumHeight(notes->fontMetrics().lineSpacing() * 4);
    notes->setTabChangesFocus(true);
    form->addRow("&Notes", notes);

    auto *error = new QLabel;
    error->setWordWrap(true);
    layout->addWidget(error);
    using Box = QDialogButtonBox;
    auto *buttons = new Box(Box::Save | Box::Cancel);
    layout->addWidget(buttons);
    auto *save = buttons->button(Box::Save);
    save->setDefault(true);
    save->setProperty("smallthingzPrimary", true);
    save->setShortcut(QKeySequence("Ctrl+Return"));
    QObject::connect(buttons, &Box::rejected, &dialog, &QDialog::reject);
    QObject::connect(buttons, &Box::accepted, &dialog, &QDialog::accept);
    if (!creating) {
        auto *remove = buttons->addButton("Delete", Box::DestructiveRole);
        remove->setAutoDefault(false);
        QObject::connect(remove, &QPushButton::clicked, &dialog, [&] {
            if (QMessageBox::question(&dialog, "Delete event", "Delete this event on all linked devices?",
                                      QMessageBox::Yes | QMessageBox::No, QMessageBox::No) == QMessageBox::Yes) {
                event["deleted"] = true;
                dialog.accept();
            }
        });
    }

    auto validate = [=] {
        QString message;
        if (title->text().trimmed().size() > 160) message = "Use at most 160 characters for the title.";
        else if (end->dateTime() <= start->dateTime()) message = "End must be after start.";
        else if (notes->toPlainText().size() > 4096) message = "Use at most 4096 characters for notes.";
        error->setText(message);
        error->setVisible(!message.isEmpty());
        save->setEnabled(message.isEmpty() && !title->text().trimmed().isEmpty());
    };
    QObject::connect(title, &QLineEdit::textChanged, &dialog, validate);
    QObject::connect(start, &QDateTimeEdit::dateTimeChanged, &dialog, validate);
    QObject::connect(end, &QDateTimeEdit::dateTimeChanged, &dialog, validate);
    QObject::connect(notes, &QPlainTextEdit::textChanged, &dialog, validate);
    validate();
    title->setFocus();
    if (dialog.exec() != QDialog::Accepted) return {};
    if (event.value("deleted").toBool()) return event;
    event["title"] = title->text().trimmed();
    event["start"] = start->dateTime().toMSecsSinceEpoch();
    event["end"] = end->dateTime().toMSecsSinceEpoch();
    event["reminder"] = reminder->currentData().isValid() ? reminder->currentData().toInt() : offset->value();
    event["color"] = color->currentIndex();
    event["notes"] = notes->toPlainText();
    event["deleted"] = false;
    return event;
}
