#pragma once

#include <smallthingz/chrome_metrics.hpp>
#include <smallthingz/widgets.hpp>
#include <QCheckBox>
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
    const auto frequency = event.value("repeat").toString();
    const bool series = !creating && !frequency.isEmpty();
    dialog.setWindowTitle(creating ? "New event" : series ? "Edit series" : "Edit event");
    const auto metrics = smallthingz::compactLayoutMetricsFor(dialog);
    const int inset = metrics.contentInset + metrics.unit;
    const int line = dialog.fontMetrics().lineSpacing();
    auto *layout = new QVBoxLayout(&dialog);
    layout->setContentsMargins(inset, inset, inset, inset);
    layout->setSpacing(metrics.sectionGap);

    auto *title = new QLineEdit(event.value("title").toString());
    auto heading = title->font();
    heading.setWeight(QFont::DemiBold);
    if (heading.pointSizeF() > 0) heading.setPointSizeF(heading.pointSizeF() * 1.25);
    else heading.setPixelSize(qRound(heading.pixelSize() * 1.25));
    title->setFont(heading);
    title->setAccessibleName("Title");
    title->setPlaceholderText("Event title");
    title->setClearButtonEnabled(true);
    title->setTextMargins(metrics.fieldPadding, metrics.unit, metrics.fieldPadding, metrics.unit);
    layout->addWidget(title);
    new QShortcut(QKeySequence::mnemonic("&Title"), &dialog, [title] { title->setFocus(); });

    auto *form = new smallthingz::FormRows(dialog, nullptr);
    form->setFieldGrowthPolicy(QFormLayout::AllNonFixedFieldsGrow);
    form->setRowWrapPolicy(QFormLayout::WrapLongRows);
    form->setLabelAlignment(Qt::AlignLeft | Qt::AlignVCenter);
    layout->addLayout(form);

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

    auto *recurrence = new QHBoxLayout;
    recurrence->setSpacing(metrics.formGap);
    auto *repeat = new QComboBox;
    repeat->addItem("Never", QString());
    for (const QString &label : QStringList{"Daily", "Weekly", "Monthly", "Yearly"})
        repeat->addItem(label, label.toLower());
    repeat->setCurrentIndex(qMax(0, repeat->findData(frequency)));
    auto *limited = new QCheckBox("&Until");
    const auto last = QDate::fromString(event.value("until").toString(), Qt::ISODate);
    limited->setChecked(last.isValid());
    auto *until = new QDateEdit;
    until->setMinimumDate(QDate(1, 1, 1));
    until->setDate(last.isValid() ? last : start->date().addMonths(1));
    until->setCalendarPopup(true);
    until->setDisplayFormat("d MMM yyyy");
    until->setAccessibleName("Last date, inclusive");
    until->setToolTip("Includes events starting on this date");
    recurrence->addWidget(repeat, 1);
    recurrence->addWidget(limited);
    recurrence->addWidget(until);
    auto *repeatLabel = new QLabel("Re&peat");
    repeatLabel->setBuddy(repeat);
    form->addRow(repeatLabel, recurrence);

    auto *reminders = new QHBoxLayout;
    reminders->setSpacing(metrics.formGap);
    auto *reminder = new QComboBox;
    reminder->addItem("None", -1);
    reminder->addItem("At start", 0);
    for (int minutes : {5, 10, 15, 30})
        reminder->addItem(QString("%1 min before").arg(minutes), minutes);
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
    auto *remindLabel = new QLabel("&Reminder");
    remindLabel->setBuddy(reminder);
    form->addRow(remindLabel, reminders);
    offset->setVisible(index < 0);

    auto *color = new QComboBox;
    color->addItems({"Blue", "Lavender", "Mint", "Rose", "Amber"});
    color->setCurrentIndex(event.value("color").toInt());
    form->addRow("&Color", color);
    auto *notes = new QPlainTextEdit;
    notes->setAccessibleName("Notes");
    notes->setPlaceholderText("Notes");
    notes->setPlainText(event.value("notes").toString());
    notes->setMinimumHeight(line * 4 + 2 * metrics.fieldPadding);
    notes->setTabChangesFocus(true);
    layout->addWidget(notes, 1);
    new QShortcut(QKeySequence::mnemonic("&Notes"), &dialog, [notes] { notes->setFocus(); });

    auto *error = smallthingz::plainTextNote({});
    layout->addWidget(error);
    using Box = QDialogButtonBox;
    auto *buttons = new Box(Box::Save | Box::Cancel);
    layout->addWidget(buttons);
    auto *save = buttons->button(Box::Save);
    if (series) save->setText("Save series");
    save->setDefault(true);
    save->setProperty("smallthingzPrimary", true);
    save->setShortcut(QKeySequence("Ctrl+Return"));
    QObject::connect(buttons, &Box::rejected, &dialog, &QDialog::reject);
    QObject::connect(buttons, &Box::accepted, &dialog, &QDialog::accept);
    if (!creating) {
        auto *remove = buttons->addButton(series ? "Delete series" : "Delete", Box::DestructiveRole);
        remove->setAutoDefault(false);
        QObject::connect(remove, &QPushButton::clicked, &dialog, [&] {
            if (QMessageBox::question(&dialog, series ? "Delete series" : "Delete event",
                                      series ? "Delete every occurrence on all linked devices?" : "Delete this event on all linked devices?",
                                      QMessageBox::Yes | QMessageBox::No, QMessageBox::No) == QMessageBox::Yes) {
                event["deleted"] = true;
                dialog.accept();
            }
        });
    }

    auto validate = [=] {
        const bool repeats = repeat->currentIndex() > 0;
        limited->setVisible(repeats);
        until->setVisible(repeats && limited->isChecked());
        QString message;
        if (title->text().trimmed().size() > 160) message = "Title exceeds 160 characters.";
        else if (end->dateTime() <= start->dateTime()) message = "End must be after start.";
        else if (repeats && limited->isChecked() && until->date() < start->date())
            message = "Last date must be on or after the start date.";
        else if (notes->toPlainText().size() > 4096) message = "Notes exceed 4096 characters.";
        error->setText(message);
        error->setVisible(!message.isEmpty());
        save->setEnabled(message.isEmpty() && !title->text().trimmed().isEmpty());
    };
    QObject::connect(title, &QLineEdit::textChanged, &dialog, validate);
    QObject::connect(start, &QDateTimeEdit::dateTimeChanged, &dialog, validate);
    QObject::connect(end, &QDateTimeEdit::dateTimeChanged, &dialog, validate);
    QObject::connect(repeat, &QComboBox::currentIndexChanged, &dialog, validate);
    QObject::connect(limited, &QCheckBox::toggled, &dialog, validate);
    QObject::connect(until, &QDateEdit::dateChanged, &dialog, validate);
    QObject::connect(notes, &QPlainTextEdit::textChanged, &dialog, validate);
    validate();
    const auto minimum = dialog.minimumSizeHint();
    dialog.resize(qMax(minimum.width(), 27 * line), minimum.height() + 2 * line);
    title->setFocus();
    if (dialog.exec() != QDialog::Accepted) return {};
    if (event.value("deleted").toBool()) return event;
    event["title"] = title->text().trimmed();
    event["start"] = start->dateTime().toMSecsSinceEpoch();
    event["end"] = end->dateTime().toMSecsSinceEpoch();
    event.remove("repeat");
    event.remove("until");
    if (repeat->currentIndex() > 0) {
        event["repeat"] = repeat->currentData().toString();
        if (limited->isChecked()) event["until"] = until->date().toString(Qt::ISODate);
    }
    event["reminder"] = reminder->currentData().isValid() ? reminder->currentData().toInt() : offset->value();
    event["color"] = color->currentIndex();
    event["notes"] = notes->toPlainText();
    event["deleted"] = false;
    return event;
}
