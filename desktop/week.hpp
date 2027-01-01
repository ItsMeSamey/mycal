#pragma once

#include <QHeaderView>
#include <QHelpEvent>
#include <QJsonObject>
#include <QMouseEvent>
#include <QPainter>
#include <QTableWidget>
#include <QToolTip>
#include <smallthingz/ui.hpp>
#include <functional>
#include "calendar_geometry.hpp"
#include <smallthingz/desktop_ui.hpp>
using smallthingz::ChromePalette::mix;

class TimeAxis final : public QHeaderView {
public:
    QDate first, selected;
    TimeAxis(Qt::Orientation axis,QWidget *parent):QHeaderView(axis,parent) {
        setSectionsClickable(axis==Qt::Horizontal);
    }
    QSize sizeHint() const override {
        return {fontMetrics().horizontalAdvance("00:00")+12,fontMetrics().height()*2+34};
    }
    void paintEvent(QPaintEvent *) override {
        QPainter p(viewport());
        p.setRenderHint(QPainter::Antialiasing);
        auto base=palette().base().color(), ink=palette().text().color(), accent=palette().highlight().color();
        auto muted=mix(base,ink,.60);
        p.fillRect(viewport()->rect(),base);
        if(orientation()==Qt::Vertical) {
            p.setPen(muted);
            for(int i=0;i<count();i+=2) {
                int y=sectionViewportPosition(i);
                p.drawText(QRect(0,i?y-11:y,width()-5,22),Qt::AlignVCenter|Qt::AlignRight,QTime(i/2,0).toString("HH:mm"));
            }
            return;
        }
        for(int i=0;i<count();++i) {
            auto d=first.addDays(i);
            const bool active=d==selected, today=d==QDate::currentDate();
            const int x=sectionViewportPosition(i),w=sectionSize(i),h=height();
            auto f=font();
            f.setWeight(QFont::DemiBold);
            p.setFont(f);
            p.setPen(active||today ? accent : muted);
            p.drawText(QRect(x,4,w,h/3),Qt::AlignCenter,p.fontMetrics().elidedText(locale().toString(d,"ddd").toUpper(),Qt::ElideRight,w));
            int size=qMin(h/2,w-2);
            QRect box(x+(w-size)/2,h-size-5,size,size);
            if(active) { p.setPen(Qt::NoPen); p.setBrush(accent); p.drawEllipse(box); }
            if(today && !active) { p.setBrush(Qt::NoBrush); p.setPen(accent); p.drawEllipse(box); }
            f.setPixelSize(h/3);
            p.setFont(f);
            p.setPen(active ? palette().highlightedText().color() : ink);
            p.drawText(box,Qt::AlignCenter,QString::number(d.day()));
        }
    }
};

class WeekGrid final : public QTableWidget {
    struct Block {
        QJsonObject event;
        int col, top, bottom, lane=0, lanes=1;
        QString time;
    };
    QList<Block> blocks;
    QLabel *corner=nullptr;
    qreal widthFactor=1.0;
    // Only a busy day needs additional width. Keep other days readable.
    void fitDays() {
        if(!first.isValid()) return;
        std::array<int,7> minWidth{};
        for(auto &b:blocks) minWidth[b.col]=qMax(minWidth[b.col],b.lanes*(fontMetrics().horizontalAdvance("00:00")+32));
        // Crowded days receive spare width but never force an overflow at the
        // fully zoomed-out week size.
        const auto widths=calendarGeometry::dayWidths(viewport()->width(),horizontalHeader()->minimumSectionSize(),widthFactor,minWidth);
        for(int c=0;c<7;++c) if(columnWidth(c)!=widths[c]) setColumnWidth(c,widths[c]);
    }
    QIcon cycle=smallthingz::systemIcon(*this,"view-refresh",QStyle::SP_BrowserReload);
    QDate first;
    QRect bounds(const Block &b) const {
        int w=columnWidth(b.col);
        int lane=isRightToLeft() ? b.lanes-b.lane-1 : b.lane;
        int left=w*lane/b.lanes, right=w*(lane+1)/b.lanes;
        return QRect(columnViewportPosition(b.col)+left+3,rowViewportPosition(0)+b.top+1,
                     qMax(1,right-left-6),b.bottom-b.top-2);
    }
    void layoutDay(int col, const QList<QJsonObject> &events) {
        const QDate date=dateAt(col);
        const int height=48*verticalHeader()->defaultSectionSize();
        const int minimum=fontMetrics().height()+8;
        auto y=[height](QTime t){return qRound(t.msecsSinceStartOfDay()/86400000.0*height);};
        int group=blocks.size();
        for(const auto &event:events) {
            auto start=QDateTime::fromMSecsSinceEpoch(event["start"].toInteger());
            auto end=QDateTime::fromMSecsSinceEpoch(event["end"].toInteger());
            if(start.date()>date || end.addMSecs(-1).date()<date) continue;
            int top=start.date()<date ? 0 : qMin(y(start.time()),height-minimum);
            int bottom=end.date()>date ? height : qMax(top+minimum,y(end.time()));
            if(start.date()==date && end.date()==date && end.time()<=start.time())
                bottom=qMin(height,top+qMax(minimum,qRound(start.msecsTo(end)*height/86400000.0)));
            auto stamp=start.date()<date ? "Until "+end.toString("HH:mm") : start.toString("HH:mm");
            if(start.date()<date && end.date()>date) stamp="All day";
            blocks.append({event,col,top,bottom,0,1,stamp});
        }
        // Local clock order can differ from epoch order at the autumn DST change.
        std::stable_sort(blocks.begin()+group,blocks.end(),[](const Block &a,const Block &b){return a.top<b.top;});
        QList<int> ends;
        int latest=0;
        auto finish=[&](int limit){
            for(int j=group;j<limit;++j) blocks[j].lanes=ends.size();
            group=limit;
            ends.clear();
        };
        // Share width only within a cluster of overlapping events.
        for(int i=group;i<blocks.size();++i) {
            auto &b=blocks[i];
            if(b.top>=latest) finish(i);
            while(b.lane<ends.size() && ends[b.lane]>b.top) ++b.lane;
            if(b.lane==ends.size()) ends.append(b.bottom);
            else ends[b.lane]=b.bottom;
            latest=qMax(latest,b.bottom);
        }
        finish(blocks.size());
    }
public:
    std::function<void(QJsonObject)> open;
    std::function<QColor(int,const QPalette &)> color;
    WeekGrid():QTableWidget(48,7) {
        setAccessibleName("Week schedule");
        setHorizontalHeader(new TimeAxis(Qt::Horizontal,this));
        setVerticalHeader(new TimeAxis(Qt::Vertical,this));
        setCornerButtonEnabled(false);
        corner=new QLabel(this);
        corner->setAlignment(Qt::AlignCenter);
        corner->setAutoFillBackground(true);
        corner->setBackgroundRole(QPalette::Base);
        corner->setAttribute(Qt::WA_TransparentForMouseEvents);
        corner->show();
        corner->raise();
        smallthingz::useSlimBar(verticalScrollBar());
        connect(horizontalHeader(),&QHeaderView::sectionClicked,this,[this](int c){setCurrentCell(currentRow(),c);});
        horizontalHeader()->setMinimumSectionSize(fontMetrics().horizontalAdvance("28")+10);
        horizontalHeader()->setSectionResizeMode(QHeaderView::Fixed);
        verticalHeader()->setSectionResizeMode(QHeaderView::Fixed);
        verticalHeader()->setDefaultSectionSize(qMax(30,fontMetrics().height()+12));
        verticalHeader()->setDefaultAlignment(Qt::AlignCenter);
        QStringList times;
        for(int i=0;i<48;++i) times << (i%2 ? QString() : QTime(i/2,0).toString("HH:mm"));
        setVerticalHeaderLabels(times);
        setVerticalScrollMode(ScrollPerPixel);
        setHorizontalScrollMode(ScrollPerPixel);
        setFrameShape(QFrame::NoFrame);
        setSelectionMode(SingleSelection);
        setEditTriggers(NoEditTriggers);
        setShowGrid(false);
    }
    struct FocalDay {
        int col=-1;
        qreal fraction=0;
        bool valid() const { return col>=0 && col<7; }
    };
    FocalDay focalDay(int x) const {
        if(viewport()->width()<=0) return {};
        x=qBound(0,x,viewport()->width()-1);
        const int col=columnAt(x);
        if(col<0) return {};
        return {col,qBound(0.,qreal(x-columnViewportPosition(col))/qMax(1,columnWidth(col)),1.)};
    }
    void setWidthFactor(qreal factor,int focal=-1,FocalDay anchor={-1,0}) {
        const auto next=qBound(1.,factor,7.);
        if(next==widthFactor && !anchor.valid()) return;
        if(focal<0) focal=columnViewportPosition(currentColumn())+columnWidth(currentColumn())/2;
        focal=qBound(0,focal,qMax(0,viewport()->width()-1));
        if(!anchor.valid()) anchor=focalDay(focal);
        if(next!=widthFactor) {
            widthFactor=next;
            fitDays();
            doItemsLayout();
        }
        if(anchor.valid()) {
            const int difference=columnViewportPosition(anchor.col)+qRound(anchor.fraction*columnWidth(anchor.col))-focal;
            horizontalScrollBar()->setValue(horizontalScrollBar()->value()+(isRightToLeft()?-difference:difference));
        }
        viewport()->update();
    }
    qreal dayWidthFactor() const {return widthFactor;}
    QDate dateAt(int col) const {return first.addDays(col);}
    void showWeek(QDate day,const QList<QJsonObject> &events) {
        const QSignalBlocker block(this);
        const bool initial=!first.isValid();
        first=day.addDays(-((day.dayOfWeek()-locale().firstDayOfWeek()+7)%7));
        corner->setText(QString("W%1").arg(first.addDays(3).weekNumber()));
        QStringList labels;
        blocks.clear();
        for(int col=0;col<7;++col) {
            labels<<locale().toString(dateAt(col),"ddd d");
            layoutDay(col,events);
        }
        setHorizontalHeaderLabels(labels);
        fitDays();
        auto *header=static_cast<TimeAxis*>(horizontalHeader());
        header->first=first; header->selected=day; header->viewport()->update();
        setCurrentCell(initial ? 18 : currentRow(),first.daysTo(day));
        if(initial) scrollTo(model()->index(24,currentColumn()),PositionAtCenter);
        viewport()->update();
    }
    QJsonObject eventAt(QPoint pos) const {
        for(const auto &b:blocks) if(bounds(b).contains(pos)) return b.event;
        return {};
    }
    void openSlot(QPoint pos) {
        auto e=eventAt(pos);
        if(e.isEmpty()) {
            auto cell=indexAt(pos);
            if(!cell.isValid()) return;
            int r=cell.row();
            QDateTime start(dateAt(cell.column()),QTime(r/2,(r%2)*30));
            if(!start.isValid() || start.time()!=QTime(r/2,(r%2)*30)) return;
            e["start"]=start.toMSecsSinceEpoch();
            e["end"]=start.addSecs(3600).toMSecsSinceEpoch();
        }
        open(e);
    }
private:
    QModelIndex anchor;
    int dragRow=-1;
    QDate dragDay;

    void cancelRange() {
        anchor=QModelIndex();
        dragRow=-1;
        viewport()->update();
    }
    QDateTime boundary(int slot) const {
        const auto day=dragDay.addDays(slot/48);
        const QTime clock(slot/2%24,slot%2*30);
        const QDateTime value(day,clock);
        return value.date()==day && value.time()==clock ? value : QDateTime();
    }
    QJsonObject rangeAt(int row) const {
        if(!anchor.isValid() || row<0 || row==anchor.row() || dateAt(anchor.column())!=dragDay) return {};
        const auto a=boundary(qMin(anchor.row(),row)), b=boundary(qMax(anchor.row(),row)+1);
        if(!a.isValid() || !b.isValid() || a>=b) return {};
        const auto start=a.toMSecsSinceEpoch(), end=b.toMSecsSinceEpoch();
        return {{"start",start},{"end",end}};
    }
    void paintSelection(QPainter &p) const {
        if(dragRow<0) return;
        const int top=qMin(anchor.row(),dragRow), bottom=qMax(anchor.row(),dragRow);
        auto rect=visualRect(anchor).united(visualRect(model()->index(dragRow,anchor.column()))).adjusted(1,1,-2,-2);
        p.save();
        p.fillRect(rect,palette().highlight());
        p.setPen(palette().highlightedText().color());
        p.drawText(rect,Qt::AlignCenter,boundary(top).toString("HH:mm")+" - "+boundary(bottom+1).toString("HH:mm"));
        p.restore();
    }
protected:
    void mousePressEvent(QMouseEvent *e) override {
        cancelRange();
        QTableWidget::mousePressEvent(e);
        if(e->button()!=Qt::LeftButton || !eventAt(e->pos()).isEmpty()) return;
        anchor=indexAt(e->pos());
        if(anchor.isValid()) dragDay=dateAt(anchor.column());
    }
    void mouseMoveEvent(QMouseEvent *e) override {
        if(!anchor.isValid() || !(e->buttons() & Qt::LeftButton)) return QTableWidget::mouseMoveEvent(e);
        const auto cell=indexAt(e->pos());
        int row=cell.column()==anchor.column() && !rangeAt(cell.row()).isEmpty() ? cell.row() : -1;
        if(row!=dragRow) {dragRow=row; viewport()->update();}
    }
    void mouseReleaseEvent(QMouseEvent *e) override {
        const auto cell=indexAt(e->pos());
        const auto range=e->button()==Qt::LeftButton && cell.column()==anchor.column()
            ? rangeAt(cell.row()) : QJsonObject();
        cancelRange();
        QTableWidget::mouseReleaseEvent(e);
        if(!range.isEmpty()) open(range);
    }
    void mouseDoubleClickEvent(QMouseEvent *e) override {
        cancelRange();
        if(e->button()==Qt::LeftButton) openSlot(e->pos());
    }
    void keyPressEvent(QKeyEvent *e) override {
        if(e->key()==Qt::Key_Escape && anchor.isValid()) {cancelRange(); return;}
        if(e->key()==Qt::Key_Return || e->key()==Qt::Key_Enter)
            openSlot(visualRect(currentIndex()).center());
        else QTableWidget::keyPressEvent(e);
    }
    bool viewportEvent(QEvent *e) override {
        if(e->type()==QEvent::ToolTip) {
            auto *help=static_cast<QHelpEvent*>(e);
            auto event=eventAt(help->pos());
            if(!event.isEmpty()) {
                auto time=[&](const char *key){return QDateTime::fromMSecsSinceEpoch(event[key].toInteger()).toString("ddd d MMM HH:mm");};
                QToolTip::showText(help->globalPos(),event["title"].toString().toHtmlEscaped()+"\n"+time("start")+" to "+time("end"),this);
                return true;
            }
        }
        return QTableWidget::viewportEvent(e);
    }
    void updateGeometries() override {
        QTableWidget::updateGeometries();
        if(corner) {
            corner->setGeometry(verticalHeader()->x(),0,verticalHeader()->width(),horizontalHeader()->height());
            corner->raise();
        }
    }
    void resizeEvent(QResizeEvent *event) override {
        QTableWidget::resizeEvent(event);
        fitDays();
    }
    void paintEvent(QPaintEvent *e) override {
        QPainter p(viewport());
        auto base=palette().base().color(),ink=palette().text().color(),accent=palette().highlight().color();
        p.fillRect(e->rect(),base);
        int today=first.daysTo(QDate::currentDate());
        for(int c=0;c<7;++c) {
            int x=columnViewportPosition(c);
            if(c==currentColumn() || !locale().weekdays().contains(Qt::DayOfWeek(dateAt(c).dayOfWeek())))
                p.fillRect(x,0,columnWidth(c),viewport()->height(),mix(base,c==currentColumn()?accent:ink,c==currentColumn()?.045:.018));
            p.setPen(mix(base,ink,.08));
            p.drawLine(x,0,x,viewport()->height());
        }
        p.setPen(mix(base,ink,.115));
        for(int r=0;r<48;r+=2) {
            int y=rowViewportPosition(r);
            p.drawLine(0,y,viewport()->width(),y);
        }
        if(hasFocus() && currentIndex().isValid() && eventAt(visualRect(currentIndex()).center()).isEmpty()) {
            p.setPen(accent);
            p.drawRect(visualRect(currentIndex()).adjusted(1,1,-2,-2));
        }
        p.setRenderHint(QPainter::Antialiasing);
        for(const auto &b:blocks) {
            auto rect=bounds(b);
            if(!rect.intersects(e->rect())) continue;
            auto hue=color(b.event["color"].toInt(),palette());
            p.save();
            p.setClipRect(rect);
            p.setPen(Qt::NoPen);
            p.setBrush(mix(base,hue,.145));
            p.drawRect(rect);
            p.setBrush(hue);
            p.drawRect(rect.x(),rect.y(),3,rect.height());
            auto text=rect.adjusted(rect.width()<76?6:10,0,-4,0);
            if(b.event.contains("repeat") && text.width()>88) {
                cycle.paint(&p,QRect(rect.right()-20,rect.top()+6,14,14));
                text.adjust(0,0,-17,0);
            }
            auto f=font();
            f.setWeight(QFont::DemiBold);
            p.setFont(f);
            const int h=fontMetrics().height()+2;
            bool detail=text.height()>=2*h+4;
            text.setTop(text.top()+(text.height()-(detail?2:1)*h)/2);
            text.setHeight(h);
            p.setPen(mix(ink,hue,.57));
            p.drawText(text,Qt::AlignVCenter|Qt::TextSingleLine,p.fontMetrics().elidedText(b.event["title"].toString(),Qt::ElideRight,text.width()));
            if(detail) {
                p.setFont(font());
                auto time=b.time;
                auto end=QDateTime::fromMSecsSinceEpoch(b.event["end"].toInteger());
                if(end.date()==dateAt(b.col) && !time.startsWith("Until")) time+=" – "+end.toString("HH:mm");
                p.drawText(text.translated(0,h),Qt::AlignVCenter,fontMetrics().horizontalAdvance(time)<=text.width()?time:b.time);
            }
            p.restore();
        }
        paintSelection(p);
        if(today>=0 && today<7) {
            int y=rowViewportPosition(0)+qRound(QTime::currentTime().msecsSinceStartOfDay()*1.0*verticalHeader()->length()/86400000.);
            int x=columnViewportPosition(today);
            p.setPen(Qt::NoPen);
            p.setBrush(accent);
            p.drawRect(x,y,columnWidth(today),2);
            p.drawEllipse(QPoint(x+4,y+1),4,4);
        }
    }
};
