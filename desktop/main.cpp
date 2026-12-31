#include <QScreen>
#include <QTemporaryDir>
#include <QStandardPaths>
#include <QJsonArray>
#include <QPainter>
#include <QFileDialog>
#include <QTimer>
#include <QSystemTrayIcon>
#include <QTableWidget>
#include <QListWidget>
#include <QSplitter>
#include <QStackedWidget>
#include <QDateEdit>
#include <QCalendarWidget>
#include <QSettings>
#include <QMainWindow>
#include <QApplication>
#include <smallthingz/ui.hpp>
#include <smallthingz/desktop_ui.hpp>
#include "store.hpp"
#include "editor.hpp"
#include "week.hpp"

using namespace smallthingz;

static QDateTime at(const QJsonObject &e, const char *key) {
    return QDateTime::fromMSecsSinceEpoch(e.value(key).toInteger());
}
static bool occurs(const QJsonObject &e, QDate d) {
    return at(e,"start").date() <= d && d <= at(e,"end").addMSecs(-1).date();
}
static QString reminder(int m) {
    if (m<0) return {};
    if (!m) return "At start";
    return (m%1440==0 ? QString::number(m/1440)+" d" :
            m%60==0 ? QString::number(m/60)+" h" : QString::number(m)+" min")+" before";
}
static QColor category(int index,const QPalette &p) {
    static constexpr int hues[]={220,264,165,343,34};
    return QColor::fromHsl(hues[qBound(0,index,4)],155,p.base().color().lightness()<128 ? 182 : 106);
}

class DayCell final : public QStyledItemDelegate {
public:
    using QStyledItemDelegate::QStyledItemDelegate;
    void paint(QPainter *p,const QStyleOptionViewItem &o,const QModelIndex &i) const override {
        const auto d=i.data(Qt::UserRole).toDate();
        const auto list=i.data(Qt::UserRole+1).toJsonArray();
        const bool selected=o.state.testFlag(QStyle::State_Selected);
        const bool today=d==QDate::currentDate();
        p->save();
        p->setClipRect(o.rect);
        const auto &pal=o.palette;
        p->fillRect(o.rect,pal.base());
        QColor accent=pal.highlight().color();
        if (selected || o.state.testFlag(QStyle::State_MouseOver)) {
            QColor wash=accent;
            wash.setAlpha(selected ? 42 : 16);
            p->fillRect(o.rect,wash);
        }
        if (selected) { p->setPen(accent); p->drawRect(o.rect.adjusted(0,0,-1,-1)); }
        auto font=o.font;
        font.setBold(today || selected);
        p->setFont(font);
        const int h=o.fontMetrics.height()+4;
        QRect r=o.rect.adjusted(6,3,-5,0);
        r.setHeight(h);
        p->setPen(today ? accent : pal.color(i.data(Qt::UserRole+2).toBool() ? QPalette::Active : QPalette::Disabled,QPalette::Text));
        p->drawText(r,Qt::AlignVCenter,QString::number(d.day()));
        if(today) p->fillRect(QRect(r.left(),r.bottom(),h,2),accent);
        p->setFont(o.font);
        const int lines=qMax(0,(o.rect.height()-h-6)/h);
        for(int n=0;n<lines && n<list.size();++n) {
            r.translate(0,h);
            if(n==lines-1 && n+1<list.size()) {
                p->setPen(pal.text().color());
                p->drawText(r,Qt::AlignVCenter,QString("+%1").arg(list.size()-n));
                break;
            }
            const auto e=list[n].toObject();
            const auto color=category(e["color"].toInt(),pal);
            p->fillRect(QRect(r.left(),r.top()+3,3,h-6),color);
            p->setPen(pal.text().color());
            p->drawText(r.adjusted(7,0,0,0),Qt::AlignVCenter|Qt::TextSingleLine,
                o.fontMetrics.elidedText(e["title"].toString(),Qt::ElideRight,r.width()-7));
        }
        p->restore();
    }
};

class Window final : public QMainWindow {
    EventStore store;
    QSettings prefs;
    QTableWidget *grid=new QTableWidget(6,7);
    WeekGrid *week=new WeekGrid;
    QStackedWidget *views=new QStackedWidget;
    QComboBox *mode=new QComboBox;
    QListWidget *agenda=new QListWidget;
    Pane *side=new Pane("",agenda);
    QDate day=QDate::currentDate(), today=day;
    QDateEdit *month=new QDateEdit;
    QSystemTrayIcon tray;
    QAction *linkAction=nullptr;
    QTimer poll;
    QDate alertDay;
    QList<QJsonObject> events;
public:
    explicit Window(const QString &path):store(path),prefs(path+"/settings.ini",QSettings::IniFormat) {
        setWindowTitle("MyCal");
        resize(1080,680);
        setWindowIcon(systemIcon(*this,"view-calendar",QStyle::SP_FileDialogDetailedView));
        auto *tools=new ChromeToolBar("Calendar",this);
        tools->setMovable(false);
        addToolBar(tools);
        auto action=[&](QString name,QString symbol,QStyle::StandardPixmap fallback,QKeySequence key,auto fn){
            auto *a=actionsFor(*this)(nullptr,name,key,fn);
            a->setIcon(systemIcon(*this,symbol,fallback));
            tools->addAction(a);
            return a;
        };
        auto *prev=action("Previous month","go-previous",QStyle::SP_ArrowLeft,Qt::Key_PageUp,[this]{movePage(-1);});
        month->setCalendarPopup(true);
        month->setDisplayFormat("MMMM yyyy");
        month->setAccessibleName("Month");
        month->setMinimumWidth(month->fontMetrics().horizontalAdvance("September 2028")+55);
        tools->addWidget(month);
        connect(month,&QDateEdit::dateChanged,this,[this](QDate d){select(d);});
        auto *next=action("Next month","go-next",QStyle::SP_ArrowRight,Qt::Key_PageDown,[this]{movePage(1);});
        auto *goToday=tools->addAction("Today",this,[this]{select(QDate::currentDate());});
        goToday->setShortcut(QKeySequence("Ctrl+T"));
        tools->addSeparator();
        mode->setAccessibleName("Calendar view");
        mode->addItems({"Month","Week"});
        tools->addWidget(mode);
        auto *spacer=new QWidget;
        spacer->setSizePolicy(QSizePolicy::Expanding,QSizePolicy::Preferred);
        tools->addWidget(spacer);
        linkAction=tools->addAction("MySync",this,[this]{linkFolder();});
        tools->addSeparator();
        auto *create=textActionButton(*this,"New event","list-add",QStyle::SP_FileDialogNewFolder,[this]{edit({});});
        create->setShortcut(QKeySequence::New);
        create->setProperty("smallthingzPrimary",true);
        tools->addWidget(create);
        auto *split=new QSplitter;
        split->setChildrenCollapsible(false);
        setCentralWidget(split);
        grid->setHorizontalHeader(new FlatHeader(grid));
        grid->horizontalHeader()->setSectionResizeMode(QHeaderView::Stretch);
        grid->verticalHeader()->setSectionResizeMode(QHeaderView::Stretch);
        grid->verticalHeader()->hide();
        grid->setFrameShape(QFrame::NoFrame);
        grid->setSelectionMode(QAbstractItemView::SingleSelection);
        grid->setEditTriggers(QAbstractItemView::NoEditTriggers);
        grid->setMouseTracking(true);
        grid->setItemDelegate(new DayCell(grid));
        QStringList days;
        for(int i=0;i<7;++i) days<<locale().standaloneDayName((locale().firstDayOfWeek()-1+i)%7+1,QLocale::ShortFormat);
        grid->setHorizontalHeaderLabels(days);
        views->addWidget(grid);
        views->addWidget(week);
        split->addWidget(views);
        split->addWidget(side);
        split->setStretchFactor(0,1);
        split->setSizes({795,285});
        agenda->setItemDelegate(new SummaryDelegate(agenda));
        agenda->setFrameShape(QFrame::NoFrame);
        compact(*agenda);
        connect(grid,&QTableWidget::currentCellChanged,this,[this](int r,int c,int,int){
            if(r>=0 && c>=0) select(grid->item(r,c)->data(Qt::UserRole).toDate());
        });
        connect(grid,&QTableWidget::cellActivated,this,[this](int,int){edit({});});
        week->color=category;
        week->open=[this](QJsonObject e){edit(e);};
        connect(week,&QTableWidget::currentCellChanged,this,[this](int,int col,int,int){
            if(col>=0 && week->dateAt(col)!=day) select(week->dateAt(col));
        });
        connect(mode,&QComboBox::currentIndexChanged,this,[this,prev,next](int index){
            views->setCurrentIndex(index);
            prefs.setValue("week",index==1);
            prev->setText(index ? "Previous week" : "Previous month");
            next->setText(index ? "Next week" : "Next month");
            const QSignalBlocker guard(month);
            month->setDisplayFormat(index ? "d MMM yyyy" : "MMMM yyyy");
            month->setAccessibleName(index ? "Week date" : "Month");
            select(day);
            views->currentWidget()->setFocus();
        });
        connect(agenda,&QListWidget::itemActivated,this,[this](QListWidgetItem *item){
            edit(item->data(Qt::UserRole).toJsonObject());
        });
        connect(&tray,&QSystemTrayIcon::messageClicked,this,[this]{
            select(alertDay); showNormal(); raise(); activateWindow();
        });
        tray.setIcon(windowIcon());
        if(QSystemTrayIcon::isSystemTrayAvailable()) tray.show();
        connect(&poll,&QTimer::timeout,this,[this]{refresh();});
        poll.start(10000);
        grid->setFocus();
        refresh(true);
        mode->setCurrentIndex(prefs.value("week",false).toBool()?1:0);
    }

    void movePage(int direction) {
        select(mode->currentIndex() ? day.addDays(7*direction) : day.addMonths(direction));
    }

    void select(QDate d) {
        if(!d.isValid() || d.year()<1 || d.year()>9999) return;
        const QSignalBlocker block(grid), dateBlock(month);
        day=d;
        month->setDate(d);
        if(mode->currentIndex()) week->showWeek(day,events);
        else showMonth(d);
        showAgenda();
    }

    void showMonth(QDate d) {
        const auto first=QDate(d.year(),d.month(),1);
        const int leading=(first.dayOfWeek()-locale().firstDayOfWeek()+7)%7;
        const auto start=first.addDays(-leading);
        grid->setRowCount((leading+d.daysInMonth()+6)/7);
        for(int i=0;i<grid->rowCount()*7;++i) {
            auto date=start.addDays(i);
            auto *item=new QTableWidgetItem;
            QJsonArray list;
            QStringList names{locale().toString(date,QLocale::LongFormat)};
            for(const auto &e:events) if(occurs(e,date)) {
                list.append(e);
                names<<e["title"].toString();
            }
            item->setData(Qt::UserRole,date);
            item->setData(Qt::UserRole+1,list);
            item->setData(Qt::UserRole+2,date.month()==d.month());
            item->setData(Qt::AccessibleTextRole,names.join(", "));
            item->setToolTip(names.join("\n").toHtmlEscaped());
            grid->setItem(i/7,i%7,item);
        }
        int index=leading+d.day()-1;
        grid->setCurrentCell(index/7,index%7);
    }

    void showAgenda() {
        side->setTitle(locale().toString(day,"dddd, d MMMM"));
        agenda->clear();
        bool upcoming=false;
        for(const auto &e:events) {
            auto a=at(e,"start"), b=at(e,"end");
            if(!occurs(e,day) && a.date()<=day) continue;
            if(a.date()>day && !upcoming) {
                upcoming=true;
                auto *heading=new QListWidgetItem("Upcoming",agenda);
                heading->setFlags(Qt::NoItemFlags);
            }
            QString detail=a.toString(a.date()==day?"HH:mm":"MMM d HH:mm")+" – "+b.toString(b.date()==a.date()?"HH:mm":"MMM d HH:mm");
            auto offset=reminder(e["reminder"].toInt());
            if(!offset.isEmpty()) detail+=" · "+offset;
            QPixmap strip(6,24);
            strip.fill(category(e["color"].toInt(),palette()));
            auto *item=new QListWidgetItem(QIcon(strip),e["title"].toString(),agenda);
            item->setData(SummaryDelegate::Subtitle,detail);
            item->setData(Qt::UserRole,e);
            item->setToolTip(detail);
            if(agenda->count()>=60 && upcoming) break;
        }
    }

    void edit(QJsonObject event) {
        if(event.isEmpty()) {
            auto start=day==QDate::currentDate() ? QDateTime::currentDateTime().addSecs(3600) : QDateTime(day,QTime(9,0));
            start.setTime(QTime(start.time().hour(),0));
            event["start"]=start.toMSecsSinceEpoch();
            event["end"]=start.addSecs(3600).toMSecsSinceEpoch();
        }
        auto result=editEvent(this,event);
        if(!result) return;
        try {
            store.save(*result);
            if(!result->value("deleted").toBool()) day=at(*result,"start").date();
            refresh(true);
        } catch(const std::exception &e) { QMessageBox::warning(this,"Save failed",e.what()); }
    }
    void linkFolder() {
        auto path=prefs.value("folder").toString();
        if(!path.isEmpty()) {
            if(QMessageBox::question(this,"Disconnect MySync?","Keep both copies and stop syncing?")!=QMessageBox::Yes) return;
            path.clear();
        } else {
            path=QFileDialog::getExistingDirectory(this,"Choose a private MySync folder");
            if(path.isEmpty() || QMessageBox::question(this,"Link MySync","Merge all event history, including deleted events, with this folder?")!=QMessageBox::Yes) return;
        }
        prefs.setValue("folder",path);
        refresh(true);
    }
    void refresh(bool force=false) {
        auto path=prefs.value("folder").toString();
        try {
            force=store.sync(path) || force;
            linkAction->setText(path.isEmpty()?"Link MySync":"MySync");
            linkAction->setToolTip(path.isEmpty()?"Link MySync":path);
        } catch(const std::exception &e) {
            linkAction->setText("MySync offline");
            linkAction->setToolTip(e.what());
            force=true;
        }
        if(force || today!=QDate::currentDate()) {
            today=QDate::currentDate();
            events=store.events();
            select(day);
        }
        const auto now=QDateTime::currentMSecsSinceEpoch();
        for(const auto &e:events) {
            const auto m=e["reminder"].toInt();
            const auto start=e["start"].toInteger();
            if(m<0 || now<start-60000LL*m || now>=e["end"].toInteger()) continue;
            auto key="notified/"+e["id"].toString();
            auto token=QString::number(start)+"/"+QString::number(m);
            if(prefs.value(key).toString()==token) continue;
            prefs.setValue(key,token);
            alertDay=at(e,"start").date();
            QString text=at(e,"start").toString("HH:mm")+"   "+e["title"].toString();
            if(tray.isVisible() && tray.supportsMessages()) tray.showMessage("MyCal",text);
            else {
                auto *notice=new QMessageBox(QMessageBox::Information,"MyCal",text,QMessageBox::Ok,this);
                notice->setTextFormat(Qt::PlainText);
                notice->setAttribute(Qt::WA_DeleteOnClose);
                notice->show();
                QApplication::alert(this);
            }
        }
    }
};

static QJsonObject sample(QDate day,int hour,QString title,int color) {
    auto start=QDateTime(day,QTime(hour,0));
    return {{"title",title},{"start",start.toMSecsSinceEpoch()},{"end",start.addSecs(3600).toMSecsSinceEpoch()},
            {"deleted",false},{"notes",""},{"color",color},{"reminder",10}};
}

int main(int argc,char **argv) {
    QApplication app(argc,argv);
    app.setApplicationName("MyCal");
    DesktopUi ui(app);
    try {
        auto args=app.arguments();
        if(args.size()==3 && args[1]=="--exchange-test") {
            EventStore exchange(args[2]);
            if(exchange.events().isEmpty()) {
                auto e=sample(QDate(2030,3,17),9,"Café",2);
                e["start"]=1900000000000LL; e["end"]=1900003600000LL;
                e["notes"]="日本語"; e["reminder"]=15;
                exchange.save(e);
                return 0;
            }
            const auto e=exchange.events().first();
            return e["title"]=="Brunch" && e["reminder"].toInt()==30 && e["start"].toInteger()==1900000000000LL && e["notes"]=="日本語" ? 0 : 6;
        }
        if(args.contains("--test")) {
            QTemporaryDir tmp;
            if(!tmp.isValid()) return 1;
            const auto day=QDate(2032,9,13);
            EventStore source(tmp.filePath("source")),peer(tmp.filePath("peer"));
            auto shared=tmp.filePath("shared");
            QDir().mkpath(shared);
            source.save(sample(day,9,"Team check-in",0));
            source.sync(shared);
            if(!peer.sync(shared) || peer.events()!=source.events()) return 2;
            auto event=peer.events().first();
            event["deleted"]=true;
            peer.save(event);
            peer.sync(shared);
            if(!source.sync(shared) || !source.events().isEmpty()) return 3;
            source.save(sample(day,9,"Team check-in",0));
            source.save(sample(day,12,"Lunch with Nina",1));
            source.save(sample(day,16,"Yoga class",2));
            int i=0;
            for(auto label:{"Studio","Pilates","Design review","Flight to Paris","Brunch","Dentist","Book club","Repair café","Concert","Coffee","Planning"}) {
                const int dates[]={1,4,6,10,11,15,17,18,23,26,27};
                source.save(sample(day.addDays(dates[i]-13),10,label,i%5));
                ++i;
            }
            Window test(tmp.filePath("source"));
            test.select(day);
            test.show();
            app.processEvents();
            if(args.size()==3 && !test.grab().save(args.last())) return 4;
            auto *mode=test.findChild<QComboBox*>();
            if(!mode) return 7;
            mode->setCurrentIndex(1);
            app.processEvents();
            auto *week=dynamic_cast<WeekGrid*>(test.findChild<QStackedWidget*>()->currentWidget());
            if(!week || week->dateAt(week->currentColumn())!=day) return 8;
            test.movePage(1);
            if(week->dateAt(week->currentColumn())!=day.addDays(7)) return 9;
            test.movePage(-1);
            auto slot=[&](int row){return week->visualRect(week->model()->index(row,week->currentColumn())).center();};
            if(!week->viewport()->rect().contains(slot(24)) || week->eventAt(slot(18))["title"]!="Team check-in") return 10;
            if(args.size()==3 && !test.grab().save(QFileInfo(args.last()).absolutePath()+"/MyCal-Week.png")) return 11;
            QJsonObject clicked;
            week->open=[&](QJsonObject e){clicked=e;};
            week->openSlot(slot(21));
            if(at(clicked,"start")!=QDateTime(day,QTime(10,30))) return 12;
            week->openSlot(slot(18));
            if(clicked["id"].toString().isEmpty()) return 13;
            auto overlap=sample(day,9,"Review",2);
            auto overnight=sample(day.addDays(-1),23,"Travel",1);
            overnight["end"]=QDateTime(day,QTime(8,30)).toMSecsSinceEpoch();
            week->showWeek(day,{clicked,overlap,overnight});
            int dx=week->columnWidth(week->currentColumn())/4;
            if(week->eventAt(slot(18)-QPoint(dx,0))==week->eventAt(slot(18)+QPoint(dx,0))) return 14;
            if(week->eventAt(slot(16))!=overnight || !week->eventAt(slot(17)).isEmpty()) return 15;
            mode->setCurrentIndex(0);
            QTimer::singleShot(0,[]{
                auto *dialog=qobject_cast<QDialog*>(QApplication::activeModalWidget());
                if(dialog) dialog->accept();
            });
            auto saved=editEvent(&test,source.events().first());
            return saved && saved->value("title")==source.events().first().value("title") ? 0:5;
        }
        Window w(QStandardPaths::writableLocation(QStandardPaths::AppLocalDataLocation));
        w.show();
        return app.exec();
    } catch(const std::exception &e) { QMessageBox::critical(nullptr,"MyCal",e.what()); return 1; }
}
