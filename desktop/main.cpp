#include <QWidgetAction>
#include <QTabBar>
#include <QScreen>
#include <QTemporaryDir>
#include <QPointer>
#include <QElapsedTimer>
#include <QThread>
#include <QSaveFile>
#include <QStandardPaths>
#include <QJsonArray>
#include <QPainter>
#include <QWheelEvent>
#include <QNativeGestureEvent>
#include <QVariantAnimation>
#include <QEventLoop>
#include "calendar_geometry_test.hpp"
#include <cmath>
#include <QThreadPool>
#include <QMessageBox>
#include <QTimer>
#include <QSystemTrayIcon>
#include <QTableWidget>
#include <QListWidget>
#include <QSplitter>
#include <QDateEdit>
#include <QCalendarWidget>
#include <QSettings>
#include <QMainWindow>
#include <QApplication>
#include <smallthingz/ui.hpp>
#include <smallthingz/desktop_ui.hpp>
#include <smallthingz/effective_palette_binding.hpp>
#include "provider.hpp"
#include "sync_test.hpp"
#include "prompts.hpp"
#include "editor.hpp"
#include "launcher.hpp"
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

class DayCell final : public QStyledItemDelegate {
public:
    using QStyledItemDelegate::QStyledItemDelegate;
    void paint(QPainter *p,const QStyleOptionViewItem &o,const QModelIndex &i) const override {
        const auto d=i.data(Qt::UserRole).toDate();
        const auto list=i.data(Qt::UserRole+1).toJsonArray();
        const bool selected=o.state.testFlag(QStyle::State_Selected);
        const bool today=d==QDate::currentDate();
        p->save();
        p->setClipRect(o.rect,Qt::IntersectClip);
        const auto &pal=o.palette;
        const auto base=pal.base().color(),ink=pal.text().color(),accent=pal.highlight().color();
        const bool current=i.data(Qt::UserRole+2).toBool();
        const bool weekend=!o.locale.weekdays().contains(Qt::DayOfWeek(d.dayOfWeek()));
        auto paper=mix(base,ink,!current ? .045 : weekend ? .018 : 0.);
        if(selected || o.state.testFlag(QStyle::State_MouseOver))
            paper=mix(paper,accent,selected ? .09 : .045);
        p->fillRect(o.rect,paper);
        p->setPen(mix(base,ink,.12));
        p->drawLine(o.rect.topRight(),o.rect.bottomRight());
        p->drawLine(o.rect.bottomLeft(),o.rect.bottomRight());
        if(selected) {
            p->setBrush(Qt::NoBrush);
            p->setPen(mix(base,accent,.7));
            p->drawRect(o.rect.adjusted(0,0,-1,-1));
        }
        auto font=o.font;
        font.setWeight(current || today ? QFont::DemiBold : QFont::Normal);
        p->setFont(font);
        // Match the row origin, height and overflow in Window::eventFilter.
        const int h=o.fontMetrics.height()+4;
        QRect r(o.rect.left()+4,o.rect.top()+3,o.rect.width()-9,h);
        const QRect number(r.left(),r.top()-1,h+1,h+1);
        if(selected || today) {
            p->setRenderHint(QPainter::Antialiasing);
            p->setPen(accent);
            p->setBrush(selected ? accent : paper);
            p->drawEllipse(number.adjusted(1,1,-1,-1));
            p->setRenderHint(QPainter::Antialiasing,false);
        }
        p->setPen(selected ? pal.highlightedText().color() : today ? accent : mix(base,ink,current ? .94 : .52));
        p->drawText(number,Qt::AlignCenter,QString::number(d.day()));
        if(d.day()==1) {
            const auto month=o.locale.standaloneMonthName(d.month(),QLocale::ShortFormat);
            const auto rest=r.adjusted(h+6,0,-2,0);
            p->setPen(mix(base,ink,.62));
            if(p->fontMetrics().horizontalAdvance(month)<=rest.width())
                p->drawText(rest,Qt::AlignVCenter|Qt::AlignLeft,month);
        }
        font.setWeight(QFont::Medium);
        p->setFont(font);
        const int lines=qMax(0,(o.rect.height()-h-6)/h);
        for(int n=0;n<lines && n<list.size();++n) {
            r.translate(0,h);
            if(n==lines-1 && n+1<list.size()) {
                font.setWeight(QFont::DemiBold);
                p->setFont(font);
                p->setPen(mix(ink,accent,.62));
                const auto count=QString("+%1").arg(list.size()-n);
                const auto more=count+" more";
                const auto text=r.adjusted(5,0,0,0);
                p->drawText(text,Qt::AlignVCenter|Qt::AlignLeft,
                    p->fontMetrics().horizontalAdvance(more)<=text.width() ? more : count);
                break;
            }
            const auto e=list[n].toObject();
            const auto hue=category(e["color"].toInt(),pal);
            const auto strip=r.adjusted(0,1,0,-1);
            p->fillRect(strip,mix(base,hue,current ? .15 : .09));
            p->fillRect(strip.left(),strip.top(),3,strip.height(),hue);
            p->setPen(mix(ink,hue,.57));
            const auto text=r.adjusted(7,0,-4,0);
            p->drawText(text,Qt::AlignVCenter|Qt::AlignLeft|Qt::TextSingleLine,
                p->fontMetrics().elidedText(e["title"].toString(),Qt::ElideRight,text.width()));
        }
        p->restore();
    }
};

/** Owns outer page geometry explicitly; the pages' own internal layouts can
 * freely reflow without the former QStackedLayout reclaiming swipe translation. */
class CalendarViewport final : public QWidget {
    QList<QWidget*> pages;
    int selected=-1;
public:
    CalendarViewport() {setObjectName("Calendar viewport");setSizePolicy(QSizePolicy::Expanding,QSizePolicy::Expanding);}
    void addWidget(QWidget *page) {
        page->setParent(this);
        pages.append(page);
        page->setGeometry(rect());
        if(selected<0) {selected=0;page->show();} else page->hide();
    }
    QWidget *currentWidget() const {return pages.value(selected,nullptr);}
    void setCurrentIndex(int index) {
        if(index==selected || index<0 || index>=pages.size())return;
        if(auto *old=currentWidget())old->hide();
        selected=index;
        auto *page=currentWidget();
        page->setGeometry(rect());
        page->show();page->raise();
    }
    void promote(QWidget *destination) {
        auto *old=currentWidget();
        if(!old || old==destination)return;
        const auto policy=old->focusPolicy();
        old->hide();
        pages[selected]=destination;
        destination->setParent(this);
        destination->setAttribute(Qt::WA_TransparentForMouseEvents,false);
        destination->setFocusPolicy(policy);
        destination->setGeometry(rect());
        destination->show();destination->raise();
        old->deleteLater();
    }
    QSize sizeHint() const override {
        QSize out;for(auto *page:pages)out=out.expandedTo(page->sizeHint());return out;
    }
    QSize minimumSizeHint() const override {
        QSize out;for(auto *page:pages)out=out.expandedTo(page->minimumSizeHint());return out;
    }
protected:
    void resizeEvent(QResizeEvent *event) override {
        QWidget::resizeEvent(event);
        for(auto *page:pages)page->resize(size());
    }
};

class Window final : public QMainWindow {
    EventStore store;
    QSettings prefs;
    QTableWidget *grid=new QTableWidget(6,7);
    WeekGrid *week=new WeekGrid;
    CalendarViewport *views=new CalendarViewport;
    QTabBar *mode=new QTabBar;
    QListWidget *agenda=new QListWidget;
    Pane *side=new Pane("",agenda);
    QDate day=QDate::currentDate(), today=day;
    QPushButton *month=new QPushButton;
    QCalendarWidget *calendar=new QCalendarWidget;
    QSystemTrayIcon tray;
    QAction *syncAction=nullptr;
    QThreadPool workers;
    std::atomic_bool stopping{false};
    bool syncing=false, pending=false, applyingView=true;
    const bool useProvider;
    const QString directory;
    QAction *agendaAction=nullptr;
    QTimer localClock, recovery;
    int attempts=0;
    QDate alertDay;
    QList<QJsonObject> series, events, reminders;
    QWidget *preview=nullptr;
    int previewDelta=0;
    qreal pageOffset=0;
    calendarGeometry::HorizontalScale horizontalScale;
    QVariantAnimation pageSnap;
    QTimer wheelEnd;
    bool zooming=false, zoomInitialWeek=false, deferredRefresh=false, deferredMode=false;
    bool pageGesture=false;
    WeekGrid::FocalDay zoomAnchor;
    int zoomFocal=0,zoomInitialX=0,zoomInitialY=0,zoomInitialRow=0;
    qreal zoomInitialWidth=1;
    QTimer zoomEnd;
    QWidget *modeSurface=nullptr;
    bool modeTarget=false;
    qreal modeProgress=0;
    QVariantAnimation modeSnap;
    qreal direction() const {return isRightToLeft() ? -1. : 1.;}
    QDate shiftedDate(int delta) const {
        return mode->currentIndex() ? day.addDays(7*delta) : day.addMonths(delta);
    }
public:
    ~Window() override {
        stopping=true;
        workers.waitForDone();
    }

    explicit Window(const QString &path, bool online=true)
        :store(path),prefs(path+"/settings.ini",QSettings::IniFormat),useProvider(online),directory(path) {
        setWindowTitle("MyCal");
        resize(1080,680);
        auto *host=new Panel(Surface::Content);
        host->box()->setContentsMargins(0,0,0,0);
        host->box()->setSpacing(0);
        setCentralWidget(host);
        auto *bar=new Panel(Surface::Content,host,QBoxLayout::LeftToRight);
        host->box()->addWidget(bar);
        auto *tools=new QHBoxLayout;
        bar->box()->setContentsMargins(12,8,16,8);
        bar->box()->addLayout(tools,1);
        auto action=[&](QString name,QString symbol,QStyle::StandardPixmap fallback,QKeySequence key,auto fn){
            auto *a=actionsFor(*this)(nullptr,name,key,fn);
            auto *button=new IconButton(name,symbol,fallback);
            a->setIcon(button->icon());
            button->setDefaultAction(a);
            button->setAutoRaise(true);
            button->setIconSize(QSize(18,18));
            tools->addWidget(button);
            return a;
        };
        tools->setSpacing(6);
        month->setFlat(true);
        month->setToolTip("Go to date");
        auto *popup=new QMenu(month);
        auto *picker=new QWidgetAction(popup);
        picker->setDefaultWidget(calendar);
        popup->addAction(picker);
        connect(month,&QPushButton::clicked,this,[this,popup]{popup->popup(month->mapToGlobal(QPoint(0,month->height())));});
        auto titleFont=font();
        titleFont.setPixelSize(fontMetrics().height()+7);
        titleFont.setWeight(QFont::DemiBold);
        month->setFont(titleFont);
        tools->addWidget(month);
        tools->addSpacing(6);
        connect(calendar,&QCalendarWidget::clicked,this,[this,popup](QDate d){popup->hide(); select(d);});
        connect(calendar,&QCalendarWidget::activated,this,[this,popup](QDate d){popup->hide(); select(d);});
        auto shortcut=[this](const QKeySequence &key,int delta){
            auto *action=new QAction(this);
            action->setShortcut(key);
            connect(action,&QAction::triggered,this,[this,delta]{movePage(delta);});
            addAction(action);
        };
        shortcut(Qt::Key_PageUp,-1);
        shortcut(Qt::Key_PageDown,1);
        tools->addStretch();
        mode->setAccessibleName("Calendar view");
        mode->setDrawBase(false);
        bindBaseWindow(*mode);
        auto tabFont=font(); tabFont.setWeight(QFont::DemiBold); mode->setFont(tabFont);
        mode->setExpanding(false);
        useFlatTabs(mode);
        mode->addTab("Month");
        mode->addTab("Week");
        bar->box()->addWidget(mode);
        tools=new QHBoxLayout;
        bar->box()->addLayout(tools,1);
        tools->addStretch(1);
        agendaAction=action("Agenda","view-list-details",QStyle::SP_FileDialogListView,QKeySequence("Ctrl+L"),[this]{
            side->setVisible(side->isHidden());
            prefs.setValue(mode->currentIndex()?"weekAgenda":"monthAgenda",!side->isHidden());
        });
        agendaAction->setCheckable(true);
        auto *more=new IconButton("Options","view-more",QStyle::SP_TitleBarMenuButton,IconButton::MetricRole::Toolbar);
        auto *menu=new QMenu(more);
        more->setMenu(menu);
        more->setPopupMode(QToolButton::InstantPopup);
        syncAction=menu->addAction("Sync now with MySync",this,[this]{requestSync();});
        tools->addWidget(more);
        tools->addSpacing(8);
        action("Today","go-jump-today",QStyle::SP_BrowserReload,QKeySequence("Ctrl+T"),[this]{select(QDate::currentDate());});
        auto *create=new QPushButton("+  New event");
        connect(create,&QPushButton::clicked,this,[this]{edit({});});
        create->setShortcut(QKeySequence::New);
        create->setObjectName("calendarNewEvent");
        bindPrimaryAction(*create);
        create->setMinimumSize(108,36);
        tools->addWidget(create);
        auto *split=new QSplitter;
        split->setChildrenCollapsible(false);
        host->box()->addWidget(split,1);
        configureMonth(grid);
        bindMonth(grid);
        bindWeek(week);
        views->installEventFilter(this);
        wheelEnd.setSingleShot(true);
        connect(&wheelEnd,&QTimer::timeout,this,[this]{finishPage();});
        zoomEnd.setSingleShot(true);
        connect(&zoomEnd,&QTimer::timeout,this,[this]{endZoom();});
        connect(&modeSnap,&QVariantAnimation::valueChanged,this,[this](const QVariant &v){displayMode(v.toReal());});
        connect(&modeSnap,&QVariantAnimation::finished,this,[this]{clearModePreview();flushDeferred();});
        connect(&pageSnap,&QVariantAnimation::valueChanged,this,[this](const QVariant &v){displayOffset(v.toReal());});
        connect(&pageSnap,&QVariantAnimation::finished,this,[this]{
            const auto delta=std::abs(pageOffset)>views->width()*.9 ? previewDelta : 0;
            int x=-1,y=-1,row=-1;
            const auto targetDate=delta?shiftedDate(delta):QDate();
            QWidget *destination=delta?preview:nullptr;
            if(auto *target=dynamic_cast<WeekGrid*>(destination)) {
                x=target->horizontalScrollBar()->value();
                y=target->verticalScrollBar()->value();
                row=target->currentRow();
            }
            if(destination)preview=nullptr;
            clearPreview();
            if(delta) {
                if(destination) {
                    // The exact mounted adjacent page becomes active only after
                    // the wheel sequence has ended. Its rows, viewport and paint
                    // state survive; the old input owner is retired.
                    if(mode->currentIndex()) week=static_cast<WeekGrid*>(destination);
                    else grid=static_cast<QTableWidget*>(destination);
                    views->promote(destination);
                    if(mode->currentIndex())bindWeek(week); else bindMonth(grid);
                }
                select(targetDate,destination!=nullptr);
                if(x>=0 && mode->currentIndex()) {
                    week->setCurrentCell(row,week->currentColumn());
                    week->horizontalScrollBar()->setValue(x);
                    week->verticalScrollBar()->setValue(y);
                }
                if(destination)destination->setFocus();
            }
            flushDeferred();
        });
        views->addWidget(grid);
        views->addWidget(week);
        split->addWidget(views);
        split->addWidget(side);
        split->setStretchFactor(0,1);
        split->setSizes({795,285});
        agenda->setItemDelegate(new SummaryDelegate(agenda));
        agenda->setFrameShape(QFrame::NoFrame);
        compact(*agenda);
        auto switchView=[this](int index){
            clearPreview();
            clearModePreview();
            views->setCurrentIndex(index);
            if (!applyingView && !zooming) {
                calendarSync::choose(prefs,index==1);
                requestSync();
            }
            bool shown=prefs.value(index?"weekAgenda":"monthAgenda",false).toBool();
            side->setVisible(shown);
            agendaAction->setChecked(shown);
            select(day);
            views->currentWidget()->setFocus();
        };
        connect(mode,&QTabBar::currentChanged,this,switchView);
        connect(agenda,&QListWidget::itemActivated,this,[this](QListWidgetItem *item){
            edit(item->data(Qt::UserRole).toJsonObject());
        });
        connect(&tray,&QSystemTrayIcon::messageClicked,this,[this]{
            select(alertDay); showNormal(); raise(); activateWindow();
        });
        tray.setIcon(windowIcon());
        if(QSystemTrayIcon::isSystemTrayAvailable()) tray.show();
        connect(&localClock,&QTimer::timeout,this,[this]{refresh(false,false); if(week->isVisible()) week->viewport()->update();});
        localClock.start(10000); // Local reminders and current-time indicator only.
        recovery.setSingleShot(true);
        connect(&recovery,&QTimer::timeout,this,[this]{requestSync(false);});
        connect(qApp,&QGuiApplication::applicationStateChanged,this,[this,away=false](Qt::ApplicationState state) mutable {
            if (state!=Qt::ApplicationActive) { away=true; return; }
            if (away && !syncing) requestSync();
            away=false;
        });
        grid->setFocus();
        refresh(true);
        if(prefs.value("week",false).toBool()) mode->setCurrentIndex(1); else switchView(0);
        applyingView=false;
    }

    void bindMonth(QTableWidget *page) {
        page->viewport()->installEventFilter(this);
        connect(page,&QTableWidget::currentCellChanged,this,[this,page](int r,int c,int,int){
            if(page==grid && r>=0 && c>=0) select(page->item(r,c)->data(Qt::UserRole).toDate());
        });
        connect(page,&QTableWidget::cellActivated,this,[this,page](int,int){if(page==grid)edit({});});
    }
    void bindWeek(WeekGrid *page) {
        page->viewport()->installEventFilter(this);
        page->horizontalHeader()->viewport()->installEventFilter(this);
        page->color=category;
        page->open=[this,page](QJsonObject e){if(page==week)edit(e);};
        connect(page,&QTableWidget::currentCellChanged,this,[this,page](int,int col,int,int){
            if(page==week && col>=0 && page->dateAt(col)!=day) select(page->dateAt(col));
        });
    }
    void configureMonth(QTableWidget *grid) {
        grid->setHorizontalHeader(new FlatHeader(grid));
        auto weekdayFont=grid->font();
        weekdayFont.setWeight(QFont::DemiBold);
        grid->horizontalHeader()->setFont(weekdayFont);
        grid->horizontalHeader()->setDefaultAlignment(Qt::AlignCenter);
        grid->horizontalHeader()->setHighlightSections(false);
        grid->horizontalHeader()->setMinimumSectionSize(grid->fontMetrics().horizontalAdvance("+9 more")+18);
        grid->horizontalHeader()->setSectionResizeMode(QHeaderView::Stretch);
        grid->verticalHeader()->setMinimumSectionSize(2*(grid->fontMetrics().height()+4)+6);
        grid->verticalHeader()->setSectionResizeMode(QHeaderView::Stretch);
        grid->verticalHeader()->hide();
        grid->setShowGrid(false);
        grid->setFrameShape(QFrame::NoFrame);
        grid->setSelectionMode(QAbstractItemView::SingleSelection);
        grid->setEditTriggers(QAbstractItemView::NoEditTriggers);
        grid->setMouseTracking(true);
        grid->setItemDelegate(new DayCell(grid));
        QStringList days;
        for(int i=0;i<7;++i) days<<locale().standaloneDayName((locale().firstDayOfWeek()-1+i)%7+1,QLocale::ShortFormat);
        grid->setHorizontalHeaderLabels(days);
    }
    bool interacting() const {return zooming || pageGesture || pageOffset!=0 || modeSurface;}
    void flushDeferred() {
        if(interacting()) return;
        if(deferredMode) {
            deferredMode=false;
            applyingView=true;
            mode->setCurrentIndex(prefs.value("week",false).toBool()?1:0);
            applyingView=false;
        }
        if(deferredRefresh) {deferredRefresh=false;select(day);}
    }
    void clearPreview() {
        wheelEnd.stop();
        pageSnap.stop();
        if(auto *actual=views->currentWidget()) actual->move(0,0);
        if(preview) {delete preview; preview=nullptr;}
        previewDelta=0;
        pageOffset=0;
        pageGesture=false;
    }
    QWidget *createPreview(bool weekly,QDate target,const QList<QJsonObject> &upcoming,int delta=0) {
        QWidget *result;
        if(weekly) {
            auto *page=new WeekGrid;
            page->setParent(views);
            page->color=category;
            page->resize(views->size());
            page->setWidthFactor(mode->currentIndex()?week->dayWidthFactor():1.);
            page->showWeek(target,upcoming);
            if(mode->currentIndex()) page->setCurrentCell(qMax(0,week->currentRow()),page->currentColumn());
            result=page;
        } else {
            auto *page=new QTableWidget(6,7,views);
            configureMonth(page);
            fillMonth(page,target,upcoming);
            result=page;
        }
        result->resize(views->size());
        result->setAttribute(Qt::WA_TransparentForMouseEvents);
        result->setFocusPolicy(Qt::NoFocus);
        result->show();
        if(auto *page=dynamic_cast<WeekGrid*>(result)) {
            page->doItemsLayout();
            auto *horizontal=page->horizontalScrollBar();
            horizontal->setValue(delta>0?horizontal->minimum():delta<0?horizontal->maximum():week->horizontalScrollBar()->value());
            if(delta==0 && zooming && zoomAnchor.valid()) page->setWidthFactor(horizontalScale.width(),zoomFocal,zoomAnchor);
            page->verticalScrollBar()->setValue(week->verticalScrollBar()->value());
        }
        return result;
    }
    void displayOffset(qreal offset) {
        if(!views->width()) return;
        pageOffset=qBound(-qreal(views->width()),offset,qreal(views->width()));
        const int delta=pageOffset<0 ? int(direction()) : pageOffset>0 ? -int(direction()) : 0;
        if(delta!=previewDelta) {
            if(preview) {delete preview; preview=nullptr;}
            previewDelta=delta;
            if(delta) {
                const auto target=shiftedDate(delta);
                if(!target.isValid()) return;
                auto upcoming=expandEvents(series,target.addDays(-42),target.addDays(42));
                preview=createPreview(mode->currentIndex(),target,upcoming,delta);
            }
        }
        views->currentWidget()->move(qRound(pageOffset),0);
        if(preview) {
            preview->move(qRound(pageOffset+previewDelta*direction()*views->width()),0);
            preview->raise();
        }
    }
    void finishPage() {
        if(!pageOffset) {flushDeferred();return;}
        const int delta=std::abs(pageOffset)>views->width()*.24 ? previewDelta : 0;
        pageSnap.stop();
        pageSnap.setStartValue(pageOffset);
        pageSnap.setEndValue(-delta*direction()*views->width());
        pageSnap.setDuration(140);
        pageSnap.setEasingCurve(QEasingCurve::OutCubic);
        pageSnap.start();
    }
    void clearModePreview() {
        modeSnap.stop();
        if(auto *actual=views->currentWidget()) actual->move(0,0);
        if(modeSurface) {delete modeSurface; modeSurface=nullptr;}
        modeProgress=0;
    }
    void displayMode(qreal progress) {
        if(!modeSurface) return;
        modeProgress=qBound(0.,progress,1.);
        const auto distance=(modeTarget?-1:1)*views->height();
        views->currentWidget()->move(0,qRound(distance*modeProgress));
        modeSurface->move(0,qRound(distance*(modeProgress-1.)));
        modeSurface->raise();
    }
    void previewMode(bool target,qreal progress) {
        modeSnap.stop();
        if(progress<=0) {if(modeSurface) clearModePreview();return;}
        if(!modeSurface || modeTarget!=target) {
            clearPreview();
            clearModePreview();
            modeTarget=target;
            modeSurface=createPreview(target,day,events);
        }
        if(target && zooming && zoomAnchor.valid())
            if(auto *page=dynamic_cast<WeekGrid*>(modeSurface)) page->setWidthFactor(horizontalScale.width(),zoomFocal,zoomAnchor);
        displayMode(progress);
    }
    void beginZoom(int focal) {
        clearPreview();
        clearModePreview();
        zooming=true;
        zoomInitialWeek=mode->currentIndex();
        zoomInitialWidth=week->dayWidthFactor();
        zoomInitialX=week->horizontalScrollBar()->value();
        zoomInitialY=week->verticalScrollBar()->value();
        zoomInitialRow=week->currentRow();
        zoomFocal=focal;
        zoomAnchor=zoomInitialWeek?week->focalDay(focal):WeekGrid::FocalDay{};
        horizontalScale.begin(zoomInitialWeek,zoomInitialWidth);
    }
    void cancelZoom() {
        if(!zooming) return;
        zoomEnd.stop();
        clearModePreview();
        // Keep zooming set while restoring mode, so a cancelled gesture never
        // publishes an intermediate preference revision.
        mode->setCurrentIndex(zoomInitialWeek?1:0);
        week->setWidthFactor(zoomInitialWidth);
        if(zoomInitialRow>=0 && week->currentColumn()>=0)
            week->setCurrentCell(zoomInitialRow,week->currentColumn());
        week->horizontalScrollBar()->setValue(zoomInitialX);
        week->verticalScrollBar()->setValue(zoomInitialY);
        zooming=false;
        zoomAnchor={};
        flushDeferred();
    }
    void endZoom() {
        if(!zooming) return;
        zoomEnd.stop();
        zooming=false;
        zoomAnchor={};
        if(modeSurface) {
            modeSnap.setStartValue(modeProgress);
            modeSnap.setEndValue(0.);
            modeSnap.setDuration(110);
            modeSnap.setEasingCurve(QEasingCurve::OutCubic);
            modeSnap.start();
        }
        if(zoomInitialWeek!=bool(mode->currentIndex())&&!applyingView) {
            deferredMode=false;
            calendarSync::choose(prefs,mode->currentIndex()==1);
            requestSync();
        }
        flushDeferred();
    }
    void horizontalZoom(qreal factor,int focal) {
        if(!std::isfinite(factor) || factor<=0) return;
        zoomFocal=focal;
        horizontalScale.advance(factor);
        if(mode->currentIndex()) {
            if(!zoomAnchor.valid()) zoomAnchor=week->focalDay(focal);
            week->setWidthFactor(horizontalScale.width(),focal,zoomAnchor);
        }
        previewMode(horizontalScale.previewWeek,horizontalScale.progress);
        if(bool(mode->currentIndex())!=horizontalScale.weekly) {
            mode->setCurrentIndex(horizontalScale.weekly?1:0);
            if(horizontalScale.weekly) {
                if(!zoomAnchor.valid()) {
                    week->setWidthFactor(horizontalScale.width(),focal);
                    zoomAnchor=week->focalDay(focal);
                } else week->setWidthFactor(horizontalScale.width(),focal,zoomAnchor);
            }
        }
    }
    bool eventFilter(QObject *target,QEvent *event) override {
        const bool schedule=target==grid->viewport() || target==week->viewport() ||
            target==week->horizontalHeader()->viewport() || target==views;
        if(schedule && event->type()==QEvent::Resize && target==views) {clearPreview(); clearModePreview(); QTimer::singleShot(0,this,[this]{flushDeferred();});}
        if(schedule && ((event->type()==QEvent::TouchCancel) ||
            (event->type()==QEvent::KeyPress && static_cast<QKeyEvent*>(event)->key()==Qt::Key_Escape))) {
            if(zooming) {cancelZoom(); return true;}
            if(pageGesture || pageOffset) {clearPreview(); flushDeferred(); return true;}
        }
        if(schedule && event->type()==QEvent::NativeGesture) {
            auto *gesture=static_cast<QNativeGestureEvent*>(event);
            const int focal=week->viewport()->mapFromGlobal(gesture->globalPosition().toPoint()).x();
            if(gesture->gestureType()==Qt::BeginNativeGesture) {
                beginZoom(focal);
            } else if(gesture->gestureType()==Qt::ZoomNativeGesture) {
                if(!zooming) beginZoom(focal);
                horizontalZoom(1.+gesture->value(),focal);
                return true;
            } else if(gesture->gestureType()==Qt::EndNativeGesture) endZoom();
        }
        if(schedule && event->type()==QEvent::Wheel) {
            auto *wheel=static_cast<QWheelEvent*>(event);
            auto pixels=wheel->pixelDelta();
            auto angle=wheel->angleDelta();
            const auto phase=wheel->phase();
            if(phase==Qt::ScrollEnd && zooming) {endZoom();return true;}
            if(wheel->modifiers()&Qt::ControlModifier) {
                if(phase==Qt::ScrollEnd) {endZoom();return true;}
                const int focal=week->viewport()->mapFromGlobal(wheel->globalPosition().toPoint()).x();
                if(!zooming || phase==Qt::ScrollBegin) beginZoom(focal);
                horizontalZoom(std::exp((pixels.isNull()?angle.y()/120.:pixels.y()/80.)*.35),focal);
                if(phase==Qt::NoScrollPhase) zoomEnd.start(170); else zoomEnd.stop();
                return true;
            }
            if(phase==Qt::ScrollBegin) {
                wheelEnd.stop();
                pageSnap.stop();
            }
            if(phase==Qt::ScrollEnd && (pageGesture || pageOffset || deferredRefresh || deferredMode)) {
                pageGesture=false;
                finishPage();
                return true;
            }
            auto x=pixels.x();
            if(!x && (wheel->modifiers()&Qt::ShiftModifier)) x=pixels.y();
            if(x && (std::abs(x)>=std::abs(pixels.y()) || (wheel->modifiers()&Qt::ShiftModifier))) {
                if(mode->currentIndex() && !pageOffset) {
                    auto *bar=week->horizontalScrollBar();
                    const int change=qRound(-x*direction());
                    if((change>0&&bar->value()<bar->maximum()) ||
                        (change<0&&bar->value()>bar->minimum())) {
                        if(phase!=Qt::NoScrollPhase) pageGesture=true;
                        bar->setValue(bar->value()+change);
                        return true;
                    }
                }
                pageSnap.stop();
                if(phase!=Qt::NoScrollPhase) pageGesture=true;
                displayOffset(pageOffset+x);
                if(phase==Qt::NoScrollPhase) wheelEnd.start(100); else wheelEnd.stop();
                return true;
            }
            if(pixels.isNull()) {
                const int horizontal=angle.x()?angle.x():(wheel->modifiers()&Qt::ShiftModifier)?angle.y():0;
                if(horizontal) {movePage(horizontal<0?int(direction()):-int(direction()));return true;}
            }
        }

        if(target==grid->viewport() && event->type()==QEvent::MouseButtonDblClick) {
            auto *mouse=static_cast<QMouseEvent*>(event);
            auto index=grid->indexAt(mouse->pos());
            const auto rect=grid->visualRect(index);
            const int h=grid->fontMetrics().height()+4;
            const int y=mouse->pos().y()-rect.top()-3;
            const int row=y/h-1, lines=(rect.height()-h-6)/h;
            auto items=index.data(Qt::UserRole+1).toJsonArray();
            if(mouse->button()==Qt::LeftButton && row>=0 && row<lines && row<items.size()) {
                if(row==lines-1 && items.size()>lines) {
                    if(side->isHidden()) agendaAction->trigger();
                    agenda->setFocus();
                } else edit(items[row].toObject());
                return true;
            }
        }
        return QMainWindow::eventFilter(target,event);
    }
    bool event(QEvent *event) override {
        if(event->type()==QEvent::WindowDeactivate) {
            if(zooming) cancelZoom();
            else if(pageGesture || pageOffset) {clearPreview(); flushDeferred();}
        }
        return QMainWindow::event(event);
    }
    void movePage(int direction) {
        select(mode->currentIndex() ? day.addDays(7*direction) : day.addMonths(direction));
    }

    void select(QDate d,bool retained=false) {
        if(!d.isValid() || d.year()<1 || d.year()>9999) return;
        const bool rebuild=!retained || deferredRefresh;
        clearPreview();
        clearModePreview();
        deferredRefresh=false;
        const QSignalBlocker block(grid), dateBlock(month);
        day=d;
        events=expandEvents(series,day.addDays(-42),day.addDays(90));
        for(const auto &e:series) if(!e.contains("repeat") && at(e,"start").date()>day.addDays(90)) events.append(e);
        calendar->setSelectedDate(d);
        month->setText(locale().toString(d,"MMMM yyyy"));
        if(mode->currentIndex()) {
            if(rebuild)week->showWeek(day,events);
            auto a=week->dateAt(0), b=week->dateAt(6);
            if(a.month()!=b.month()) month->setText(locale().toString(a,a.year()!=b.year() ? "MMM yyyy" : "MMM")+" – "+locale().toString(b,"MMM yyyy"));
        }
        else if(rebuild)showMonth(d);
        showAgenda();
    }

    void showMonth(QDate d) {fillMonth(grid,d,events);}
    void fillMonth(QTableWidget *grid,QDate d,const QList<QJsonObject> &events) {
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
        const bool recurring=event.contains("repeat");
        if(recurring) {
            event=store.series(event);
            if(event.isEmpty()) return;
        }
        if(event.isEmpty()) {
            auto start=day==QDate::currentDate() ? QDateTime::currentDateTime().addSecs(3600) : QDateTime(day,QTime(9,0));
            start.setTime(QTime(start.time().hour(),0));
            event["start"]=start.toMSecsSinceEpoch();
            event["end"]=start.addSecs(3600).toMSecsSinceEpoch();
        }
        auto result=editEvent(this,event);
        while(result) {
            try {
                store.save(*result);
            } catch(const std::exception &e) {
                const bool deleting=result->value("deleted").toBool();
                if(confirmAction(this,deleting ? "Could not delete event" : "Could not save event",
                                 result->value("title").toString(),deleting ? "Retry deletion" : "Retry save",
                                 QString::fromUtf8(e.what()))) continue;
                if(deleting) return;
                result=editEvent(this,*result);
                continue;
            }
            if(!result->value("deleted").toBool() && (!recurring || expandEvents({*result},day,day).isEmpty())) day=at(*result,"start").date();
            refresh(true);
            return;
        }
    }
    void requestSync(bool restart=true) {
        if (!useProvider) return;
        if (restart) attempts=0;
        recovery.stop();
        if (syncing) {
            pending=true;
            return;
        }
        syncing=true;
        syncAction->setText("Syncing with MySync…");
        const auto revision=calendarSync::preference(prefs);
        workers.start([this,revision] {
            QString result,error;
            try {
                calendarSync::Provider api;
                result=calendarSync::reconcile(api,directory,revision,stopping);
            } catch (const std::exception &e) {
                error=QString::fromUtf8(e.what());
            }
            QMetaObject::invokeMethod(this,[this,result,error] {
                syncing=false;
                syncAction->setText(error.isEmpty() ? "Sync now with MySync" : "MySync offline · Retry");
                syncAction->setToolTip(error);
                if (calendarSync::apply(prefs,result)) {
                    if(interacting()) deferredMode=true;
                    else {
                        applyingView=true;
                        mode->setCurrentIndex(result.endsWith('1') ? 1 : 0);
                        applyingView=false;
                    }
                }
                refresh(false,false);
                if (pending) {
                    pending=false;
                    requestSync();
                } else if (error.isEmpty()) {
                    attempts=0;
                } else {
                    static constexpr int delays[]={30000,120000,900000};
                    if (attempts<3) recovery.start(delays[attempts++]);
                }
            },Qt::QueuedConnection);
        });
    }
    void refresh(bool force=false, bool sync=true) {
        if (sync) requestSync();
        try {
            force=store.reload() || force;
        } catch(const std::exception &e) {
            syncAction->setText("Calendar unavailable");
            syncAction->setToolTip(e.what());
            force=true;
        }
        if(force || today!=QDate::currentDate()) {
            today=QDate::currentDate();
            series=store.events();
            reminders=expandEvents(series,today,today.addDays(8));
            if(interacting()) deferredRefresh=true; else select(day);
        }
        const auto now=QDateTime::currentMSecsSinceEpoch();
        for(const auto &e:reminders) {
            const auto m=e["reminder"].toInt();
            const auto start=e["start"].toInteger();
            if(m<0 || now<start-60000LL*m || now>=e["end"].toInteger()) continue;
            auto key="notified/"+e["id"].toString();
            if(e.contains("repeat")) key+="/"+QString::number(start);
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


// Private ordinary executable fixture: same existing widgets stay mounted
// across three effective application-palette changes. A separate real named
// native profile transition must still qualify the platform watcher.
static bool testLivePaletteRoles(QApplication &app,bool named=false) {
    auto fail=[](const char *stage) { qWarning() << "MYCAL_PALETTE_FIXTURE_FAIL" << stage;return false; };
    QTemporaryDir tmp;
    if(!tmp.isValid())return fail("temporary directory");
    const auto initial=app.palette();
    struct Restore {QApplication &app;QPalette palette;bool synthetic;~Restore(){if(synthetic)app.setPalette(palette);}} restore{app,initial,!named};
    Window window(tmp.path(),false);
    window.show();app.processEvents();
    QPointer<QTabBar> tabs=window.findChild<QTabBar*>();
    QPointer<QPushButton> create=window.findChild<QPushButton*>("calendarNewEvent");
    if(!tabs || !create)return fail("mounted main controls missing");
    auto palette=[&](bool dark,const QColor &accent){
        auto roles=initial;
        for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}) {
            roles.setColor(group,QPalette::Base,dark?QColor("#202327"):QColor("#f7f8f9"));
            roles.setColor(group,QPalette::Window,dark?QColor("#303338"):QColor("#e3e4e5"));
            roles.setColor(group,QPalette::Text,dark?QColor("#dddddf"):QColor("#192028"));
            roles.setColor(group,QPalette::WindowText,dark?QColor("#eeeeef"):QColor("#24272a"));
            roles.setColor(group,QPalette::Highlight,group==QPalette::Disabled?QColor("#667788"):accent);
            roles.setColor(group,QPalette::HighlightedText,dark?QColor("#ffffff"):QColor("#101010"));
            roles.setColor(group,QPalette::ButtonText,group==QPalette::Disabled?QColor("#8899aa"):roles.color(group,QPalette::Text));
        }
        return roles;
    };
    const QList<QPalette> changes{palette(false,QColor("#2876c0")),palette(true,QColor("#cf8040")),palette(false,QColor("#437e55"))};
    const QString configPath="/profile/config/kdeglobals";
    const QByteArray lightConfig="[General]\nColorScheme=BreezeLight\n";
    const QList<QByteArray> namedSteps{lightConfig+"AccentColor=151,47,109\n","[General]\nColorScheme=BreezeDark\n",lightConfig};
    auto readProfile=[](const QString &path) {
        QFile file(path);
        if(!file.open(QIODevice::ReadOnly))return QByteArray{};
        return file.readAll();
    };
    auto role=[](const QByteArray &bytes,const QByteArray &section,const QByteArray &key) {
        bool in=false;
        for(const auto &line:bytes.split('\n')) {
            if(line.startsWith('['))in=line=="[Colors:"+section+"]";
            if(in&&line.startsWith(key+'=')) {
                const auto rgb=line.mid(key.size()+1).split(',');
                if(rgb.size()==3)return QColor(rgb[0].toInt(),rgb[1].toInt(),rgb[2].toInt());
                return QColor{};
            }
        }
        return QColor{};
    };
    const auto light=named?readProfile("/profiles/BreezeLight.colors"):QByteArray{};
    const auto dark=named?readProfile("/profiles/BreezeDark.colors"):QByteArray{};
    if(named&&(light.isEmpty()||dark.isEmpty()||readProfile(configPath)!=lightConfig))return fail("named fixture profile input");
    auto namedMatches=[&](int step){
        const auto &profile=step==1?dark:light;
        const auto window=role(profile,"Window","BackgroundNormal"),base=role(profile,"View","BackgroundNormal"),
            highlight=step==0?QColor(151,47,109):role(profile,"Selection","BackgroundNormal");
        if(!window.isValid()||!base.isValid()||!highlight.isValid())return false;
        for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}) {
            const auto p=app.palette();
            if(p.color(group,QPalette::Window)!=window||p.color(group,QPalette::Base)!=base||
                p.color(group,QPalette::Highlight)!=highlight)return false;
        }
        return true;
    };
    if(named&&!namedMatches(2))return fail("initial named palette");
    auto primary=[&](QPushButton *button,const QPalette &effective,bool destructive=false,bool report=true){
        if(!button || !button->property("smallthingzPrimary").toBool())return report?fail("primary property or owner"):false;
        for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled}) {
            const auto red=destructive&&group!=QPalette::Disabled;
            if(button->palette().color(group,QPalette::Highlight)!=(red?QColor("#b32635"):effective.color(group,QPalette::Highlight)) ||
               button->palette().color(group,QPalette::HighlightedText)!=(red?QColor(Qt::white):effective.color(group,QPalette::HighlightedText)) ||
               button->palette().color(group,QPalette::ButtonText)!=effective.color(group,QPalette::ButtonText)) {
                if(report)qWarning() << "MYCAL_PALETTE_PRIMARY_ROLE" << button->objectName() << int(group)
                    << "actual" << button->palette().color(group,QPalette::Highlight)
                    << button->palette().color(group,QPalette::HighlightedText)
                    << button->palette().color(group,QPalette::ButtonText)
                    << "expected" << (red?QColor("#b32635"):effective.color(group,QPalette::Highlight))
                    << (red?QColor(Qt::white):effective.color(group,QPalette::HighlightedText))
                    << effective.color(group,QPalette::ButtonText);
                return false;
            }
        }
        return true;
    };
    auto mounted=[&](const QPalette &effective,bool report=true){
        if(!tabs || !create || !primary(create,effective,false,report))return report?fail("main primary"):false;
        for(auto group:{QPalette::Active,QPalette::Inactive,QPalette::Disabled})
            if(tabs->palette().color(group,QPalette::Window)!=effective.color(group,QPalette::Base)) {
                if(report)qWarning() << "MYCAL_PALETTE_TAB_ROLE" << int(group)
                    << tabs->palette().color(group,QPalette::Window) << effective.color(group,QPalette::Base);
                return false;
            }
        return true;
    };
    auto primaryPixel=[&](QPushButton *button,const QPalette &effective,bool destructive=false) {
        if(!button || !button->isVisible())return false;
        QStyleOptionButton option;option.initFrom(button);
        const auto group=option.palette.currentColorGroup();
        const auto enabled=option.state.testFlag(QStyle::State_Enabled);
        const auto expected=enabled?(destructive?QColor("#b32635"):effective.color(group,QPalette::Highlight))
                                   :effective.color(group,QPalette::Button);
        const auto image=button->grab().toImage();
        if(image.width()<4 || image.height()<4)return false;
        const auto actual=image.pixelColor(1,image.height()/2);
        qWarning()<<"MYCAL_PALETTE_SETTLED_PIXEL"<<button->objectName()<<int(group)<<enabled<<actual<<expected;
        return actual==expected;
    };
    // QApplication's authoritative palette can update before normal QWidget
    // ApplicationPaletteChange delivery. V7 proved both real inherited
    // widget roles and pixels converge through the event loop. Yield genuine
    // queued turns until the SAME oracle holds, within existing fixture
    // deadlines; never set a widget palette or force a style repolish.
    auto settle=[&](const char *stage,int step,int budget,const QElapsedTimer &timer,auto ready,auto alive) {
        const qint64 watcherNs=timer.nsecsElapsed();
        const bool immediate=alive()&&timer.elapsed()<=budget&&ready();bool okay=immediate;int turns=0;
        while(!okay&&alive()&&timer.elapsed()<budget) {
            QEventLoop loop;
            QMetaObject::invokeMethod(&loop,&QEventLoop::quit,Qt::QueuedConnection);
            loop.exec(QEventLoop::AllEvents);
            ++turns;okay=alive()&&timer.elapsed()<=budget&&ready();
        }
        const auto totalNs=timer.nsecsElapsed();
        qWarning()<<"MYCAL_PALETTE_EVENT_CONVERGENCE"<<stage<<step<<immediate<<okay<<turns<<watcherNs<<totalNs-watcherNs<<totalNs;
        return okay;
    };
    auto apply=[&](int step,QPalette &effective,const QElapsedTimer &elapsed){
        if(!named) {
            effective=changes[step];
            app.setPalette(effective);
            const bool same = app.palette().color(QPalette::Active,QPalette::Highlight)==effective.color(QPalette::Active,QPalette::Highlight);
            if(!same)qWarning() << "MYCAL_PALETTE_APPLICATION_ROLE" << step << app.palette().color(QPalette::Active,QPalette::Highlight) << effective.color(QPalette::Active,QPalette::Highlight);
            return same;
        }
        // Wait for the real watcher/application signal, not a fixed sleep.
        QSaveFile file(configPath);
        if(!file.open(QIODevice::WriteOnly)||file.write(namedSteps[step])!=namedSteps[step].size()||!file.commit())return fail("named config atomic write");
        while(!namedMatches(step)&&elapsed.elapsed()<3500) {
            QEventLoop loop;
            QTimer limit;limit.setSingleShot(true);
            QObject::connect(&limit,&QTimer::timeout,&loop,&QEventLoop::quit);
            QObject::connect(&app,&QGuiApplication::paletteChanged,&loop,&QEventLoop::quit);
            if(!namedMatches(step)) {
                limit.start(qMax(1,3500-int(elapsed.elapsed())));
                loop.exec(QEventLoop::AllEvents);
            }
        }
        if(!namedMatches(step)||elapsed.elapsed()>3500){qWarning()<<"MYCAL_PALETTE_NAMED_TIMEOUT"<<step;return false;}
        effective=app.palette();return true;
    };
    // Bound modal ownership even if the backend fails to expose an active
    // modal widget: only a direct visible dialog of this private Window is
    // eligible, never another app window. A failed fixture must not hang.
    auto ownedModal=[&]() -> QDialog* {
        if(auto *dialog=qobject_cast<QDialog*>(QApplication::activeModalWidget()))
            if(dialog->parentWidget()==&window)return dialog;
        for(auto *dialog:window.findChildren<QDialog*>(QString(),Qt::FindDirectChildrenOnly))
            if(dialog->isVisible() && dialog->isModal())return dialog;
        return nullptr;
    };
    QTimer deadline;
    deadline.setSingleShot(true);
    QObject::connect(&deadline,&QTimer::timeout,&window,[&]{
        if(auto *dialog=ownedModal())dialog->reject();
        else QApplication::exit(132);
    });
    bool editOkay=false;
    deadline.start(named?15000:2000);
    QTimer::singleShot(0,&window,[&]{
        QPointer<QDialog> dialog=ownedModal();
        if(!dialog){fail("owned modal missing");return;}
        QPointer<QPushButton> save=dialog->findChild<QPushButton*>("save");
        QPointer<QPlainTextEdit> notes=dialog->findChild<QPlainTextEdit*>("calendarNotes");
        QPointer<QWidget> stripe=dialog->findChild<QWidget*>("calendarCategoryStripe");
        QPointer<QButtonGroup> choices=dialog->findChild<QButtonGroup*>();
        bool okay=save&&notes&&stripe&&choices&&choices->checkedId()>=0;
        if(!okay)qWarning() << "MYCAL_PALETTE_EDITOR_OWNERS" << bool(save) << bool(notes) << bool(stripe) << bool(choices) << (choices?choices->checkedId():-1);
        for(int step=0;step<changes.size();++step) {
            QPalette effective;QElapsedTimer stepTimer;stepTimer.start();
            if(!okay || !dialog || !apply(step,effective,stepTimer) || !dialog || !save || !notes || !stripe || !choices)
                {qWarning() << "MYCAL_PALETTE_EDITOR_STEP_ADMISSION" << step;okay=false;break;}
            const auto fill=ChromePalette::mix(effective.base().color(),effective.text().color(),effective.base().color().lightness()<128?.145:.065);
            auto alive=[&]{return deadline.isActive()&&dialog&&save&&notes&&stripe&&choices&&create&&tabs;};
            auto ready=[&]{return mounted(effective,false)&&primary(save,effective,false,false)
                && dialog->palette().window().color()==effective.base().color()
                && notes->styleSheet().contains("background:"+fill.name())
                && notes->styleSheet().contains("border-color:"+effective.highlight().color().name())
                && stripe->palette().window().color()==category(choices->checkedId(),effective);};
            const bool settled=settle("editor",step,named?3500:2000,stepTimer,ready,alive);
            if(!alive()){okay=false;break;}
            okay=settled&&mounted(effective)&&primary(save,effective) && dialog->palette().window().color()==effective.base().color()
                && notes->styleSheet().contains("background:"+fill.name())
                && notes->styleSheet().contains("border-color:"+effective.highlight().color().name())
                && stripe->palette().window().color()==category(choices->checkedId(),effective)
                && primaryPixel(create,effective)&&primaryPixel(save,effective);
            if(!okay)qWarning() << "MYCAL_PALETTE_EDITOR_ROLES" << step
                << "dialog" << dialog->palette().window().color() << effective.base().color()
                << "field" << notes->styleSheet() << fill.name() << effective.highlight().color().name()
                << "stripe" << stripe->palette().window().color() << category(choices->checkedId(),effective);
        }
        editOkay=okay;
        if(dialog)dialog->reject();
    });
    editEvent(&window,sample(QDate(2032,9,13),9,"Palette fixture",2));
    deadline.stop();
    if(!editOkay)return fail("editor roles");
    bool confirmOkay=false;
    deadline.start(named?15000:2000);
    QTimer::singleShot(0,&window,[&]{
        QPointer<QDialog> dialog=ownedModal();
        if(!dialog){fail("owned modal missing");return;}
        QPointer<QPushButton> accept=dialog->findChild<QPushButton*>("calendarConfirm");
        bool okay=bool(accept);if(!okay)fail("confirm accept missing");
        for(int step=0;step<changes.size();++step) {
            QPalette effective;QElapsedTimer stepTimer;stepTimer.start();
            if(!okay || !dialog || !apply(step,effective,stepTimer) || !dialog || !accept){qWarning() << "MYCAL_PALETTE_CONFIRM_STEP_ADMISSION" << step;okay=false;break;}
            auto alive=[&]{return deadline.isActive()&&dialog&&accept&&create&&tabs;};
            auto ready=[&]{return mounted(effective,false)&&primary(accept,effective,true,false)
                && dialog->palette().window().color()==effective.base().color();};
            const bool settled=settle("confirm",step,named?3500:2000,stepTimer,ready,alive);
            if(!alive()){okay=false;break;}
            okay=settled&&mounted(effective)&&primary(accept,effective,true) && dialog->palette().window().color()==effective.base().color()
                && primaryPixel(create,effective)&&primaryPixel(accept,effective,true);
            if(!okay)qWarning() << "MYCAL_PALETTE_CONFIRM_ROLES" << step << dialog->palette().window().color() << effective.base().color();
        }
        confirmOkay=okay;
        if(dialog)dialog->reject();
    });
    const auto accepted=confirmAction(&window,"Delete event?","This cannot be undone.","Delete event",{},true);
    deadline.stop();
    if(accepted||!confirmOkay)return fail("confirm roles or unexpectedly accepted");
    return true;
}

int main(int argc,char **argv) {
    QApplication app(argc,argv);
    const bool named=app.arguments().size()==2&&app.arguments()[1]=="--test-native-palette";
    // Test-only route writes only the private guardian's profile. Fail
    // before DesktopUi construction if the real user context is present.
    if(named&&(qEnvironmentVariable("HOME")!="/home/fixture"||
       qEnvironmentVariable("XDG_CONFIG_HOME")!="/profile/config"||
       QStandardPaths::writableLocation(QStandardPaths::GenericConfigLocation)!="/profile/config"||
       qEnvironmentVariable("XDG_CURRENT_DESKTOP")!="mywm"||
       !qEnvironmentVariable("QT_QPA_PLATFORMTHEME").isEmpty()||
       !QFileInfo("/profile/config/kdeglobals").isFile()||
       QFileInfo("/profile/config/kdeglobals").isSymLink()))return 133;
    app.setApplicationName("MyCal");
    app.setWindowIcon(calendarIcon());
    app.setDesktopFileName("itsmesamey.mycal");
    auto type=app.font();
    if(type.pointSizeF()>0 && type.pointSizeF()<10) type.setPointSizeF(10);
    app.setFont(type);
    DesktopThemeOptions options;
    options.nativePaletteRoles=true;
    DesktopUi ui(app,options);
    try {
        auto args=app.arguments();
        if(named||(args.size()==2 && args[1]=="--test-palette")) return testLivePaletteRoles(app,named)?0:131;
        if(args.size()>1 && args[1]=="--test-sync") {
            QFile input,output;
            if (args.size()!=3 || !input.open(stdin,QIODevice::ReadOnly)
                || !output.open(stdout,QIODevice::WriteOnly)) return 1;
            auto doc=QJsonDocument::fromJson(input.readAll());
            if (!doc.isObject()) return 1;
            auto values=doc.object();
            calendarSync::Fixture fixture{values};
            calendarSync::exchange(fixture,args[2]);
            output.write(QJsonDocument(values).toJson(QJsonDocument::Compact));
            return 0;
        }
        if(args.size()==3 && args[1]=="--exchange-test") {
            EventStore exchange(args[2]);
            if(exchange.events().isEmpty()) {
                auto e=sample(QDate(2030,3,17),9,"Café",2);
                e["start"]=1900000000000LL; e["end"]=1900003600000LL;
                e["notes"]="日本語"; e["reminder"]=15;
                e["repeat"]="weekly"; e["until"]="2031-01-15";
                exchange.save(e);
                return 0;
            }
            const auto e=exchange.events().first();
            return e["repeat"]=="weekly" && e["until"]=="2031-01-15" && e["title"]=="Brunch" && e["reminder"].toInt()==30 && e["start"].toInteger()==1900000000000LL && e["notes"]=="日本語" ? 0 : 6;
        }
        if(args.contains("--test")) {
            if(!testCalendarGeometry()) return 81;
            if(qEnvironmentVariableIsSet("MYCAL_TEST_DARK")) ui.setThemeMode(ThemeMode::Dark);
            QTemporaryDir tmp;
            if(!tmp.isValid()) return 1;
            const auto day=QDate(2032,9,13);
            EventStore source(tmp.filePath("source")),peer(tmp.filePath("peer"));
            if (!calendarSync::testSync(tmp.path(),sample(day,9,"Sample",1))) return 27;
            QJsonObject values;
            calendarSync::Fixture first{values},second=first;
            second.device=QString(64,'a');
            auto replicate=[&] {
                calendarSync::exchange(first,tmp.filePath("source"));
                calendarSync::exchange(second,tmp.filePath("peer"));
            };
            source.save(sample(day,9,"Team check-in",0));
            replicate();
            if(!peer.reload() || peer.events()!=source.events()) return 2;
            auto event=peer.events().first();
            event["deleted"]=true;
            peer.save(event);
            calendarSync::exchange(second,tmp.filePath("peer"));
            calendarSync::exchange(first,tmp.filePath("source"));
            if(!source.reload() || !source.events().isEmpty()) return 3;
            source.save(sample(day,9,"Team check-in",0));
            auto standup=sample(day,9,"Standup",0);
            standup["repeat"]="daily";
            standup["until"]=day.addDays(4).toString(Qt::ISODate);
            standup["start"]=at(standup,"start").addSecs(-1800).toMSecsSinceEpoch();
            standup["end"]=at(standup,"start").addSecs(1800).toMSecsSinceEpoch();
            source.save(standup);
            auto copies=expandEvents({standup},day,day.addDays(8));
            if(copies.size()!=5 || at(copies.last(),"start").date()!=day.addDays(4)) return 18;
            auto monthly=sample(QDate(2028,1,31),11,"Month end",3);
            monthly["repeat"]="monthly";
            auto months=expandEvents({monthly},QDate(2028,1,1),QDate(2028,3,31));
            if(months.size()!=2 || at(months.last(),"start").date()!=QDate(2028,3,31)) return 19;
            replicate();
            peer.reload();
            auto copy=expandEvents(peer.events(),day.addDays(3),day.addDays(3));
            if(copy.isEmpty() || peer.series(copy.first())["start"]!=standup["start"]) return 20;
            source.save(sample(day.addDays(2),10,"Demo",3));
            source.save(sample(day,12,"Lunch with Nina",1));
            source.save(sample(day,16,"Yoga class",2));
            int i=0;
            for(auto label:{"Studio","Pilates","Design review","Flight to Paris","Brunch","Dentist","Book club","Repair café","Concert","Coffee","Planning"}) {
                const int dates[]={1,4,6,10,11,15,17,18,23,26,27};
                source.save(sample(day.addDays(dates[i]-13),10,label,i%5));
                ++i;
            }
            Window test(tmp.filePath("source"),false);
            test.select(day);
            test.show();
            app.processEvents();
            if(args.size()==3 && !test.grab().save(args.last())) return 4;
            auto *mode=test.findChild<QTabBar*>();
            if(!mode) return 7;
            mode->setCurrentIndex(1);
            app.processEvents();
            auto *stack=dynamic_cast<CalendarViewport*>(test.findChild<QWidget*>("Calendar viewport"));
            if(!stack)return 100;
            auto *week=dynamic_cast<WeekGrid*>(stack->currentWidget());
            if(!week || week->dateAt(week->currentColumn())!=day) return 8;
            // A real mounted viewport must move on the first input, before the
            // selected date is committed, and settle onto the adjacent week.
            auto wheel=[&](int x,Qt::ScrollPhase phase) {
                QWheelEvent event(QPointF(80,100),week->viewport()->mapToGlobal(QPoint(80,100)),
                    QPoint(x,0),QPoint(),Qt::NoButton,Qt::NoModifier,phase,false);
                QCoreApplication::sendEvent(week->viewport(),&event);
            };
            auto settle=[] {
                QEventLoop loop;
                QTimer::singleShot(260,&loop,&QEventLoop::quit);
                loop.exec();
            };
            const int width=week->width();
            wheel(0,Qt::ScrollBegin);
            wheel(-width/3,Qt::ScrollUpdate);
            if(week->x()>=0 || week->dateAt(week->currentColumn())!=day) return 82;
            const int heldOffset=week->x();
            week->updateGeometry();
            settle(); // a real touchpad pause longer than the mouse-wheel fallback
            if(week->x()!=heldOffset || week->dateAt(week->currentColumn())!=day) return 90;
            wheel(width/6,Qt::ScrollUpdate);
            if(week->x()>=0 || week->x()<=-width/3) return 83;
            wheel(-width/2,Qt::ScrollUpdate);
            auto adjacent=[&]{
                for(auto *candidate:stack->findChildren<QWidget*>(QString(),Qt::FindDirectChildrenOnly))
                    if(auto *view=dynamic_cast<WeekGrid*>(candidate);view && view!=week && view->isVisible())return view;
                return static_cast<WeekGrid*>(nullptr);
            };
            auto *firstNext=adjacent();
            if(!firstNext)return 101;
            wheel(0,Qt::ScrollEnd);
            settle();
            week=dynamic_cast<WeekGrid*>(stack->currentWidget());
            if(week!=firstNext || week->dateAt(week->currentColumn())!=day.addDays(7) || week->x()!=0) return 9;
            test.movePage(-1);
            // A short interrupted swipe returns to the same date.
            auto *beforeCancel=week;
            wheel(width/10,Qt::ScrollUpdate);
            wheel(0,Qt::ScrollEnd);
            settle();
            if(stack->currentWidget()!=beforeCancel || week->x()!=0 || week->dateAt(week->currentColumn())!=day) return 84;
            // A sync update deferred during an exact reversal must be flushed
            // when the gesture returns to zero rather than waiting for another action.
            wheel(-width/4,Qt::ScrollUpdate);
            source.save(sample(day,7,"Deferred during swipe",2));
            test.refresh(true,false);
            wheel(width/4,Qt::ScrollUpdate);
            wheel(0,Qt::ScrollEnd);
            settle();
            auto delayed=week->visualRect(week->model()->index(14,week->currentColumn())).center();
            if(week->eventAt(delayed)["title"]!="Deferred during swipe") return 87;
            week->setWidthFactor(4.);
            app.processEvents();
            auto *horizontal=week->horizontalScrollBar();
            if(horizontal->maximum()<=0) return 85;
            horizontal->setValue(horizontal->maximum());
            wheel(-width/3,Qt::ScrollUpdate);
            WeekGrid *destination=adjacent();
            if(!destination || destination->horizontalScrollBar()->value()!=0) return 88;
            const int desiredY=destination->verticalScrollBar()->value(), desiredRow=destination->currentRow();
            wheel(-width/3,Qt::ScrollUpdate);
            wheel(0,Qt::ScrollEnd);
            settle();
            week=dynamic_cast<WeekGrid*>(stack->currentWidget());
            if(week!=destination)return 102;
            horizontal=week->horizontalScrollBar();
            if(week->dateAt(week->currentColumn())!=day.addDays(7) ||
                horizontal->value()!=0 || week->verticalScrollBar()->value()!=desiredY ||
                week->currentRow()!=desiredRow || week->dayWidthFactor()!=4.) return 89;
            test.movePage(-1);
            week->setWidthFactor(1.);
            app.processEvents();
            if(horizontal->maximum()!=0) return 86;
            // Native touchpad/ctrl-wheel equivalents use one logical anchor
            // even when the centroid moves and the week is temporarily clamped.
            auto pinch=[&](int focal,int dy,Qt::ScrollPhase phase){
                auto *active=dynamic_cast<QAbstractItemView*>(stack->currentWidget());
                auto *receiver=active->viewport();
                const auto global=week->viewport()->mapToGlobal(QPoint(focal,100));
                QWheelEvent event(QPointF(receiver->mapFromGlobal(global)),QPointF(global),QPoint(0,dy),QPoint(),
                    Qt::NoButton,Qt::ControlModifier,phase,false);
                QCoreApplication::sendEvent(receiver,&event);
            };
            auto sameDay=[](WeekGrid::FocalDay a,WeekGrid::FocalDay b) {
                return a.valid() && b.valid() && a.col==b.col && std::abs(a.fraction-b.fraction)<.035;
            };
            week->setWidthFactor(4.);
            app.processEvents();
            horizontal->setValue(horizontal->maximum()/2);
            const int originalX=horizontal->value(), originalY=week->verticalScrollBar()->value(),
                originalRow=week->currentRow(), focus=week->viewport()->width()/2;
            const auto anchor=week->focalDay(focus);
            pinch(focus,0,Qt::ScrollBegin);
            pinch(focus+25,-66,Qt::ScrollUpdate);
            if(!sameDay(anchor,week->focalDay(focus+25))) return 91;
            pinch(focus+40,-252,Qt::ScrollUpdate);
            if(mode->currentIndex()!=1 || std::abs(week->dayWidthFactor()-1.)>.04) return 92;
            pinch(focus+40,-100,Qt::ScrollUpdate);
            if(mode->currentIndex()!=0) return 93;
            pinch(focus-20,389,Qt::ScrollUpdate);
            if(mode->currentIndex()!=1 || !sameDay(anchor,week->focalDay(focus-20))) return 94;
            QKeyEvent cancel(QEvent::KeyPress,Qt::Key_Escape,Qt::NoModifier);
            QCoreApplication::sendEvent(week->viewport(),&cancel);
            if(mode->currentIndex()!=1 || week->dayWidthFactor()!=4. || horizontal->value()!=originalX ||
                week->verticalScrollBar()->value()!=originalY || week->currentRow()!=originalRow ||
                week->dateAt(week->currentColumn())!=day) return 95;
            test.setLayoutDirection(Qt::RightToLeft);
            app.processEvents();
            if(!week->isRightToLeft()) return 96;
            horizontal->setValue(horizontal->maximum()/2);
            const int rtlFocus=week->viewport()->width()/2;
            const auto rtlAnchor=week->focalDay(rtlFocus);
            pinch(rtlFocus,0,Qt::ScrollBegin);
            pinch(rtlFocus-25,-66,Qt::ScrollUpdate);
            if(!sameDay(rtlAnchor,week->focalDay(rtlFocus-25))) return 97;
            pinch(rtlFocus-25,0,Qt::ScrollEnd);
            week->setWidthFactor(1.);
            app.processEvents();
            wheel(0,Qt::ScrollBegin);
            wheel(width/3,Qt::ScrollUpdate);
            if(week->x()<=0 || week->dateAt(week->currentColumn())!=day) return 98;
            wheel(width/3,Qt::ScrollUpdate);
            auto *rtlNext=adjacent();
            if(!rtlNext)return 103;
            wheel(0,Qt::ScrollEnd);
            settle();
            week=dynamic_cast<WeekGrid*>(stack->currentWidget());
            if(week!=rtlNext || week->dateAt(week->currentColumn())!=day.addDays(7) || week->x()!=0) return 99;
            test.movePage(-1);
            test.setLayoutDirection(Qt::LeftToRight);
            app.processEvents();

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
            auto drag=[&](int from,int to,bool cancel){
                clicked={};
                auto send=[&](QEvent::Type type,int row,Qt::MouseButton button){
                    QPoint pos=slot(row);
                    QMouseEvent event(type,pos,week->viewport()->mapToGlobal(pos),button,
                                      type==QEvent::MouseButtonRelease?Qt::NoButton:Qt::LeftButton,Qt::NoModifier);
                    QApplication::sendEvent(week->viewport(),&event);
                };
                send(QEvent::MouseButtonPress,from,Qt::LeftButton);
                send(QEvent::MouseMove,to,Qt::NoButton);
                if(cancel) {
                    QKeyEvent key(QEvent::KeyPress,Qt::Key_Escape,Qt::NoModifier);
                    QApplication::sendEvent(week,&key);
                }
                send(QEvent::MouseButtonRelease,to,Qt::LeftButton);
            };
            drag(20,22,false);
            if(at(clicked,"start").time()!=QTime(10,0) || at(clicked,"end").time()!=QTime(11,30)) return 16;
            drag(22,20,true);
            if(!clicked.isEmpty()) return 17;
            week->showWeek(day,{sample(day,9,"A",0),sample(day,9,"B",1),sample(day,9,"C",2)});
            dx=week->columnWidth(week->currentColumn())/3;
            for(int i=-1;i<=1;++i) if(week->eventAt(slot(18)+QPoint(i*dx,0))["title"]!=QString(QChar(66+i))) return 21;
            mode->setCurrentIndex(0);
            QTimer::singleShot(50,[&]{
                auto *dialog=qobject_cast<QDialog*>(QApplication::activeModalWidget());
                if(dialog) {
                    if(args.size()==3) dialog->grab().save(QFileInfo(args.last()).absolutePath()+"/MyCal-Editor.png");
                    dialog->accept();
                }
            });
            auto saved=editEvent(&test,peer.series(copy.first()));
            if(!saved || saved->value("repeat")!="daily" || saved->value("until")!=standup["until"]) return 22;
            if(saved->value("title")!=standup["title"] || saved->value("start")!=standup["start"] ||
               saved->value("end")!=standup["end"] || saved->value("reminder")!=standup["reminder"]) return 5;
            auto capture=[&](QDialog *dialog,QString name) {
                if(args.size()==3) dialog->grab().save(QFileInfo(args.last()).absolutePath()+"/"+name+".png");
            };
            bool valid=false;
            QTimer::singleShot(50,[&]{
                auto *dialog=qobject_cast<QDialog*>(QApplication::activeModalWidget());
                if(!dialog) return;
                auto *title=dialog->findChild<QLineEdit*>("title");
                auto *save=dialog->findChild<QPushButton*>("save");
                auto *time=dialog->findChild<QTimeEdit*>("Start time");
                auto *end=dialog->findChild<QTimeEdit*>("End time");
                auto *reminder=dialog->findChild<QComboBox*>("Reminder");
                auto *minutes=dialog->findChild<QSpinBox*>();
                if(!title || !save || !time || !end || !reminder || !minutes ||
                   save->isEnabled() || minutes->isVisible()) return dialog->reject();
                title->setText("Product planning with the design and engineering teams");
                title->setCursorPosition(0);
                dialog->resize(420,dialog->minimumSizeHint().height());
                time->setTime(QTime(23,30));
                if(end->time()!=QTime(0,30)) return dialog->reject();
                reminder->setCurrentIndex(reminder->count()-1);
                minutes->setValue(25);
                auto *colors=dialog->findChild<QButtonGroup*>();
                colors->button(3)->click();
                dialog->layout()->activate();
                capture(dialog,"MyCal-Narrow");
                auto *repeat=dialog->findChild<QComboBox*>("Repeat");
                repeat->setCurrentIndex(1);
                dialog->findChild<QComboBox*>("Series end")->setCurrentIndex(1);
                dialog->layout()->activate();
                capture(dialog,"MyCal-Narrow-Series");
                repeat->setCurrentIndex(0);
                if(!minutes->isVisible() || !save->isEnabled()) return dialog->reject();
                valid=true;
                save->click();
            });
            auto draft=sample(day,9,"",1);
            auto created=editEvent(&test,draft);
            if(!valid || !created || created->value("color")!=3 || created->value("reminder")!=25 ||
               at(*created,"end").date()!=day.addDays(1)) return 23;
            QTimer::singleShot(50,[&]{
                if(auto *dialog=qobject_cast<QDialog*>(QApplication::activeModalWidget())) {
                    capture(dialog,"MyCal-Confirm");
                    dialog->reject();
                }
            });
            if(confirmAction(&test,"Delete series?","All occurrences will be deleted.","Delete series","Standup",true)) return 24;
            if(qgetenv("TZ")=="America/New_York") {
                auto changeStart=[&](QDate date,QTime time) {
                    QTimer::singleShot(50,[time]{
                        auto *dialog=qobject_cast<QDialog*>(QApplication::activeModalWidget());
                        dialog->findChild<QTimeEdit*>("Start time")->setTime(time);
                        auto *save=dialog->findChild<QPushButton*>("save");
                        if(save->isEnabled()) save->click();
                        else dialog->reject();
                    });
                    return editEvent(&test,sample(date,0,"DST",0));
                };
                if(changeStart({2026,3,8},{2,30})) return 25;
                auto fall=changeStart({2026,11,1},{1,30});
                if(!fall || at(*fall,"start").secsTo(at(*fall,"end"))!=3600 ||
                   at(*fall,"end").time()!=QTime(1,30)) return 26;
            }
            return 0;
        }
        Window w(QStandardPaths::writableLocation(QStandardPaths::AppLocalDataLocation));
        w.show();
        return app.exec();
    } catch(const std::exception &e) {
        if (app.arguments().contains("--test-sync") || app.arguments().contains("--test") || app.arguments().contains("--test-palette") || app.arguments().contains("--test-native-palette"))
            qWarning("%s",e.what());
        else QMessageBox::critical(nullptr,"MyCal",e.what());
        return 1;
    }
}
