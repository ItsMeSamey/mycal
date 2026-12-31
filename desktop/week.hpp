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

class WeekGrid final : public QTableWidget {
    struct Block {
        QJsonObject event;
        int col, top, bottom, lane=0, lanes=1;
        QString time;
    };
    QList<Block> blocks;
    QDate first;
    QRect bounds(const Block &b) const {
        int w=columnWidth(b.col);
        int lane=isRightToLeft() ? b.lanes-b.lane-1 : b.lane;
        int left=w*lane/b.lanes, right=w*(lane+1)/b.lanes;
        return QRect(columnViewportPosition(b.col)+left+2,rowViewportPosition(0)+b.top+1,
                     qMax(1,right-left-3),b.bottom-b.top-2);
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
        setHorizontalHeader(new smallthingz::FlatHeader(this));
        horizontalHeader()->setMinimumSectionSize(fontMetrics().horizontalAdvance("Wed 28")+18);
        horizontalHeader()->setSectionResizeMode(QHeaderView::Stretch);
        verticalHeader()->setSectionResizeMode(QHeaderView::Fixed);
        verticalHeader()->setDefaultSectionSize(fontMetrics().height()+14);
        verticalHeader()->setDefaultAlignment(Qt::AlignCenter);
        QStringList times;
        for(int i=0;i<48;++i) times << (i%2 ? QString() : QTime(i/2,0).toString("HH:mm"));
        setVerticalHeaderLabels(times);
        setVerticalScrollMode(ScrollPerPixel);
        setFrameShape(QFrame::NoFrame);
        setSelectionMode(SingleSelection);
        setEditTriggers(NoEditTriggers);
        setShowGrid(false);
    }
    QDate dateAt(int col) const {return first.addDays(col);}
    void showWeek(QDate day,const QList<QJsonObject> &events) {
        const QSignalBlocker block(this);
        const bool initial=!first.isValid();
        first=day.addDays(-((day.dayOfWeek()-locale().firstDayOfWeek()+7)%7));
        QStringList labels;
        blocks.clear();
        for(int col=0;col<7;++col) {
            labels<<locale().toString(dateAt(col),"ddd d");
            layoutDay(col,events);
        }
        setHorizontalHeaderLabels(labels);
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
protected:
    void mouseDoubleClickEvent(QMouseEvent *e) override {
        if(e->button()==Qt::LeftButton) openSlot(e->pos());
    }
    void keyPressEvent(QKeyEvent *e) override {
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
    void paintEvent(QPaintEvent *e) override {
        QTableWidget::paintEvent(e);
        QPainter p(viewport());
        auto line=palette().text().color(),accent=palette().highlight().color();
        for(int c=0;c<7;++c) {
            int x=columnViewportPosition(c);
            if(c==currentColumn() || dateAt(c)==QDate::currentDate()) {
                accent.setAlpha(c==currentColumn()?19:10);
                p.fillRect(x,0,columnWidth(c),viewport()->height(),accent);
            }
            line.setAlpha(35);
            p.setPen(line);
            p.drawLine(x,0,x,viewport()->height());
        }
        for(int r=0;r<48;++r) {
            line.setAlpha(r%2 ? 14 : 38);
            p.setPen(line);
            int y=rowViewportPosition(r);
            p.drawLine(0,y,viewport()->width(),y);
        }
        for(const auto &b:blocks) {
            auto rect=bounds(b);
            if(!rect.intersects(e->rect())) continue;
            auto ink=color(b.event["color"].toInt(),palette()),fill=ink;
            fill.setAlpha(42);
            p.fillRect(rect,palette().base());
            p.fillRect(rect,fill);
            p.fillRect(rect.left(),rect.top(),qMin(3,rect.width()),rect.height(),ink);
            p.save();
            p.setClipRect(rect);
            auto text=rect.adjusted(7,3,-3,-2);
            if(text.height()>=2*fontMetrics().height()) {
                p.setPen(ink);
                p.drawText(text,Qt::AlignTop,b.time);
                text.setTop(text.top()+fontMetrics().height()+1);
            }
            p.setPen(palette().text().color());
            p.drawText(text,Qt::AlignTop|Qt::TextSingleLine,
                       fontMetrics().elidedText(b.event["title"].toString(),Qt::ElideRight,text.width()));
            p.restore();
        }
    }
};
