#pragma once
#include "prompts.hpp"
#include <smallthingz/surface_palette.hpp>
#include <smallthingz/effective_palette_binding.hpp>
#include <QPointer>
#include <QButtonGroup>
#include <QComboBox>
#include <QDateTimeEdit>
#include <QJsonObject>
#include <QLineEdit>
#include <QPainter>
#include <QPlainTextEdit>
#include <QShortcut>
#include <QSpinBox>
#include <QTimer>
#include <optional>

static QColor category(int index,const QPalette &p) {
    static constexpr int hues[]={220,264,165,343,34};
    return QColor::fromHsl(hues[qBound(0,index,4)],155,p.base().color().lightness()<128 ? 182 : 106);
}

// Qt still owns the editor, popup placement and keyboard handling.
template<class T> class Picker final : public T {
    void paintEvent(QPaintEvent *event) override {
        T::paintEvent(event);
        QPainter p(this);
        p.setRenderHint(QPainter::Antialiasing);
        auto ink=this->palette().text().color();
        ink.setAlpha(160);
        p.setPen(QPen(ink,1.5,Qt::SolidLine,Qt::RoundCap,Qt::RoundJoin));
        QPoint c(this->isRightToLeft()?14:this->width()-14,this->height()/2);
        p.drawPolyline(QPolygon{c+QPoint(-4,-2),c+QPoint(0,2),c+QPoint(4,-2)});
    }
};
class ColorChoice final : public QAbstractButton {
    int index;
public:
    ColorChoice(int value, const QString &name):index(value) {
        setText(name);
        setToolTip(name);
        setCheckable(true);
        setCursor(Qt::PointingHandCursor);
        setFocusPolicy(Qt::StrongFocus);
        setFixedSize(sizeHint());
    }
    QSize sizeHint() const override {
        int size=qMax(30,fontMetrics().height()+12);
        return {size,size};
    }
    void paintEvent(QPaintEvent *) override {
        QPainter p(this);
        p.setRenderHint(QPainter::Antialiasing);
        auto ink=category(index,palette());
        p.setPen(Qt::NoPen);
        p.setBrush(ink);
        p.drawEllipse(rect().adjusted(4,4,-4,-4));
        if(isChecked()) {
            p.setPen(QPen(ink.lightness()<150?Qt::white:Qt::black,2,Qt::SolidLine,Qt::RoundCap,Qt::RoundJoin));
            auto c=rect().center();
            p.drawPolyline(QPolygon{c+QPoint(-4,0),c+QPoint(0,4),c+QPoint(6,-3)});
        }
        if(hasFocus() || underMouse()) {
            p.setPen(QPen(ink,1));
            p.setBrush(Qt::NoBrush);
            p.drawEllipse(rect().adjusted(1,1,-1,-1));
        }
    }
};

inline std::optional<QJsonObject> editEvent(QWidget *parent, QJsonObject event) {
    using namespace smallthingz;
    QDialog dialog(parent);
    const bool creating=event.value("id").toString().isEmpty();
    const auto frequency=event.value("repeat").toString();
    const bool series=!creating && !frequency.isEmpty();
    dialog.setWindowTitle(creating?"New event":series?"Edit series":"Edit event");
    bindBaseWindow(dialog);
    auto *layout=new QVBoxLayout(&dialog);
    const auto metrics=compactLayoutMetricsFor(dialog);
    const int line=dialog.fontMetrics().height(), unit=metrics.unit;
    const int space=unit*6;
    layout->setContentsMargins(space,space,space,space);
    layout->setSpacing(unit*3);
    auto bindField=[&](QWidget &widget) {
        bindEffectivePalette(widget,[&widget](const QPalette &palette) {
            const auto fill=ChromePalette::mix(palette.base().color(),palette.text().color(),palette.base().color().lightness()<128?.145:.065);
            const auto style=QString(
                "QAbstractSpinBox, QComboBox, QPlainTextEdit {background:%1; border:1px solid transparent; padding:5px 8px;}"
                "QAbstractSpinBox:focus, QComboBox:focus, QPlainTextEdit:focus {border-color:%2;}"
                "QComboBox::drop-down,QDateEdit::drop-down {border:none; width:24px;}"
            ).arg(fill.name(),palette.highlight().color().name());
            if(widget.styleSheet()!=style) widget.setStyleSheet(style);
        });
    };
    auto field=[&](QWidget *w,const QString &name) {
        w->setAccessibleName(name);
        w->setObjectName(name);
        bindField(*w);
        w->setMinimumHeight(line+18);
        w->setSizePolicy(QSizePolicy::Expanding,QSizePolicy::Fixed);
    };
    auto *title=new QLineEdit(event.value("title").toString());
    auto heading=title->font();
    heading.setPixelSize(line+8);
    heading.setWeight(QFont::DemiBold);
    title->setFont(heading);
    title->setFrame(false);
    title->setAccessibleName("Title");
    title->setObjectName("title");
    title->setPlaceholderText("Event title");
    auto *stripe=new QWidget;
    stripe->setFixedWidth(4);
    stripe->setAutoFillBackground(true);
    auto *headline=new QHBoxLayout;
    headline->setSpacing(unit*3);
    headline->addWidget(stripe);
    headline->addWidget(title,1);
    layout->addLayout(headline);
    auto divider=[&] {
        auto *rule=new QWidget;
        rule->setFixedHeight(1);
        rule->setAutoFillBackground(true);
        bindEffectivePalette(*rule,[rule](const QPalette &palette) {
            auto roles=paletteRoleOverrides(palette);
            for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled})
                roles.setColor(group,QPalette::Window,ChromePalette::mix(palette.color(group,QPalette::Base),palette.color(group,QPalette::Text),.14));
            rule->setPalette(roles);
        });
        layout->addWidget(rule);
    };
    divider();
    auto *form=new FormRows(dialog,nullptr);
    form->setFieldGrowthPolicy(QFormLayout::AllNonFixedFieldsGrow);
    form->setRowWrapPolicy(QFormLayout::WrapLongRows);
    form->setHorizontalSpacing(unit*5);
    form->setVerticalSpacing(unit*2);
    form->setLabelAlignment(Qt::AlignLeft | Qt::AlignVCenter);
    layout->addLayout(form);
    auto row=[&](QString name,QString symbol,QWidget *buddy) {
        auto *label=new QWidget;
        auto *parts=new QHBoxLayout(label);
        parts->setContentsMargins(0,0,0,0);
        parts->setSpacing(unit*2);
        auto *icon=new QLabel;
        icon->setPixmap(systemIcon(dialog,symbol,QStyle::SP_FileIcon).pixmap(line+2));
        auto *text=new QLabel(name);
        text->setBuddy(buddy);
        parts->addWidget(icon);
        parts->addWidget(text);
        auto *fields=new QHBoxLayout;
        fields->setSpacing(unit*2);
        form->addRow(label,fields);
        return fields;
    };
    auto dateField=[&](QString name,QDateTime value) {
        auto *date=new Picker<QDateEdit>;
        auto *time=new QTimeEdit;
        date->setMinimumDate(QDate(1,1,1));
        date->setCalendarPopup(true);
        date->setDisplayFormat("ddd, d MMM yyyy");
        time->setDisplayFormat("HH:mm");
        time->setAlignment(Qt::AlignCenter);
        time->setButtonSymbols(QAbstractSpinBox::NoButtons);
        date->setDate(value.date());
        time->setTime(value.time());
        field(date,name+" date");
        field(time,name+" time");
        time->setFixedWidth(qMax(84,line*5));
        auto *fields=row(name,"clock",date);
        fields->addWidget(date,1);
        fields->addWidget(time);
        return std::make_pair(date,time);
    };
    auto next=QDateTime::currentDateTime().addSecs(3600);
    next.setTime(QTime(next.time().hour(),0));
    const auto initial=QDateTime::fromMSecsSinceEpoch(event.value("start").toInteger(next.toMSecsSinceEpoch()));
    const auto finish=QDateTime::fromMSecsSinceEpoch(event.value("end").toInteger(initial.addSecs(3600).toMSecsSinceEpoch()));
    auto start=dateField("Start",initial);
    auto end=dateField("End",finish);
    auto read=[](auto pair,QDateTime original) {
        auto d=pair.first->date();
        auto t=pair.second->time();
        if(original.date()==d && original.time()==t) return original;
        QDateTime value(d,t);
        return value.date()==d && value.time()==t ? value : QDateTime{};
    };
    auto from=[&]{return read(start,initial);};
    auto expectedEnd=finish;
    auto to=[&]{return read(end,expectedEnd);};
    qint64 duration=initial.msecsTo(finish);
    auto shift=[&] {
        auto value=from().addMSecs(duration);
        if(!value.isValid()) return;
        expectedEnd=value;
        QSignalBlocker a(end.first),b(end.second);
        end.first->setDate(value.date());
        end.second->setTime(value.time());
    };
    auto length=[&] {
        auto delta=from().msecsTo(to());
        if(delta>0) duration=delta;
    };
    QObject::connect(start.first,&QDateEdit::dateChanged,&dialog,shift);
    QObject::connect(start.second,&QTimeEdit::timeChanged,&dialog,shift);
    QObject::connect(end.first,&QDateEdit::dateChanged,&dialog,length);
    QObject::connect(end.second,&QTimeEdit::timeChanged,&dialog,length);
    auto *repeat=new Picker<QComboBox>;
    repeat->addItem("Never",QString());
    for(const auto &s:QStringList{"Daily","Weekly","Monthly","Yearly"}) repeat->addItem(s,s.toLower());
    repeat->setCurrentIndex(qMax(0,repeat->findData(frequency)));
    field(repeat,"Repeat");
    auto *recurrence=row("Repeat","view-refresh",repeat);
    recurrence->addWidget(repeat,1);
    const auto last=QDate::fromString(event.value("until").toString(),Qt::ISODate);
    auto *limited=new Picker<QComboBox>;
    limited->addItems({"No end","Until"});
    limited->setCurrentIndex(last.isValid()?1:0);
    field(limited,"Series end");
    auto *until=new Picker<QDateEdit>;
    until->setMinimumDate(QDate(1,1,1));
    until->setCalendarPopup(true);
    until->setDisplayFormat("d MMM yyyy");
    until->setDate(last.isValid()?last:initial.date().addMonths(1));
    field(until,"Last date, inclusive");
    recurrence->addWidget(limited);
    recurrence->addWidget(until);
    auto *reminder=new Picker<QComboBox>;
    auto *reminders=row("Reminder","notifications",reminder);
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
    field(reminder,"Reminder");
    field(offset,"Minutes before event");
    offset->setButtonSymbols(QAbstractSpinBox::NoButtons);
    offset->setVisible(index<0);
    auto *colors=new QButtonGroup(&dialog);
    auto *swatches=new QHBoxLayout;
    swatches->setSpacing(unit);
    for(const auto &name:QStringList{"Blue","Lavender","Mint","Rose","Amber"}) {
        int i=colors->buttons().size();
        auto *color=new ColorChoice(i,name);
        colors->addButton(color,i);
        swatches->addWidget(color);
    }
    swatches->addStretch();
    row("Color","view-grid",colors->button(0))->addLayout(swatches);
    stripe->setObjectName("calendarCategoryStripe");
    auto updateStripe=[stripe,choice=QPointer<QButtonGroup>(colors)](const QPalette &palette) {
        if(!choice || choice->checkedId()<0) return;
        auto roles=paletteRoleOverrides(palette);
        for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}) {
            auto selected=palette;
            selected.setCurrentColorGroup(group);
            roles.setColor(group,QPalette::Window,category(choice->checkedId(),selected));
        }
        stripe->setPalette(roles);
    };
    bindEffectivePalette(*stripe,updateStripe);
    QObject::connect(colors,&QButtonGroup::idToggled,stripe,[updateStripe](int,bool checked){
        if(checked) updateStripe(qApp->palette());
    });
    colors->button(qBound(0,event.value("color").toInt(),4))->setChecked(true);
    auto *notes=new QPlainTextEdit;
    notes->setTabChangesFocus(true);
    notes->setPlainText(event.value("notes").toString());
    notes->setPlaceholderText("Add notes");
    notes->setAccessibleName("Notes");
    notes->setObjectName("calendarNotes");
    bindField(*notes);
    notes->setMinimumHeight(3*line+12);
    layout->addWidget(notes,1);
    new QShortcut(QKeySequence::mnemonic("&Notes"),&dialog,[notes]{notes->setFocus();});
    new QShortcut(QKeySequence::mnemonic("&Title"),&dialog,[title]{title->setFocus();});
    auto *error=plainTextNote({});
    layout->addWidget(error);
    auto *footer=new QHBoxLayout;
    layout->addLayout(footer);
    if(!creating) {
        auto *remove=new IconButton(series?"Delete series":"Delete event","edit-delete",QStyle::SP_TrashIcon,IconButton::MetricRole::Toolbar);
        remove->setAutoRaise(true);
        footer->addWidget(remove);
        QObject::connect(remove,&QToolButton::clicked,&dialog,[&]{
            if(confirmAction(&dialog,series?"Delete series?":"Delete event?",
                series?"All occurrences will be deleted.":"This cannot be undone.",
                series?"Delete series":"Delete event",event.value("title").toString(),true)) {
                event["deleted"]=true;
                dialog.accept();
            }
        });
    }
    footer->addStretch();
    auto *cancel=new QPushButton("Cancel");
    auto *save=new QPushButton(series?"Save series":"Save");
    cancel->setFlat(true);
    cancel->setAutoDefault(false);
    save->setDefault(true);
    save->setObjectName("save");
    bindPrimaryAction(*save);
    save->setShortcut(QKeySequence("Ctrl+Return"));
    for(auto *button:{cancel,save}) {
        button->setMinimumSize(line*6,line+20);
        footer->addWidget(button);
    }
    QObject::connect(cancel,&QPushButton::clicked,&dialog,&QDialog::reject);
    QObject::connect(save,&QPushButton::clicked,&dialog,&QDialog::accept);
    auto validate=[&] {
        bool repeats=repeat->currentIndex()>0;
        limited->setVisible(repeats);
        until->setVisible(repeats && limited->currentIndex()==1);
        QString message;
        if(title->text().trimmed().toUcs4().size()>160) message="Title exceeds 160 characters.";
        else if(!from().isValid() || !to().isValid()) message="This local time does not exist.";
        else if(to()<=from()) message="End must be after start.";
        else if(repeats && limited->currentIndex()==1 && until->date()<from().date())
            message="Last date must be on or after the start date.";
        else if(notes->toPlainText().toUcs4().size()>4096) message="Notes exceed 4096 characters.";
        error->setText(message);
        error->setVisible(!message.isEmpty());
        save->setEnabled(message.isEmpty() && !title->text().trimmed().isEmpty());
    };
    QObject::connect(title,&QLineEdit::textChanged,&dialog,validate);
    for(auto *date:{start.first,end.first,until}) QObject::connect(date,&QDateEdit::dateChanged,&dialog,validate);
    for(auto *time:{start.second,end.second}) QObject::connect(time,&QTimeEdit::timeChanged,&dialog,validate);
    for(auto *combo:{repeat,limited}) QObject::connect(combo,&QComboBox::currentIndexChanged,&dialog,validate);
    QObject::connect(notes,&QPlainTextEdit::textChanged,&dialog,validate);
    validate();
    dialog.resize(qMax(520,31*line),dialog.minimumSizeHint().height()+line);
    title->setFocus();
    QTimer::singleShot(0,title,[title]{title->deselect(); title->setCursorPosition(0);});
    if(dialog.exec()!=QDialog::Accepted) return {};
    if(event.value("deleted").toBool()) return event;
    event["title"]=title->text().trimmed();
    event["start"]=from().toMSecsSinceEpoch();
    event["end"]=to().toMSecsSinceEpoch();
    event.remove("repeat");
    event.remove("until");
    if (repeat->currentIndex() > 0) {
        event["repeat"] = repeat->currentData().toString();
        if (limited->currentIndex()==1) event["until"] = until->date().toString(Qt::ISODate);
    }
    event["reminder"] = reminder->currentData().isValid() ? reminder->currentData().toInt() : offset->value();
    event["color"] = colors->checkedId();
    event["notes"] = notes->toPlainText();
    event["deleted"] = false;
    return event;
}
