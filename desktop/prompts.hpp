#pragma once

#include <smallthingz/chrome_metrics.hpp>
#include <smallthingz/widgets.hpp>
#include <smallthingz/wrapped_selectable_text.hpp>
#include <QDialog>
#include <QLabel>
#include <QPushButton>
#include <QVBoxLayout>

inline bool confirmAction(QWidget *parent, const QString &heading, const QString &message,
                          const QString &action, const QString &detail = {}, bool destructive = false)
{
    QDialog dialog(parent);
    auto page=dialog.palette();
    page.setColor(QPalette::Window,page.color(QPalette::Base));
    dialog.setPalette(page);
    dialog.setWindowTitle("MyCal");
    dialog.setAccessibleName(heading);
    const auto metrics = smallthingz::compactLayoutMetricsFor(dialog);
    const int inset = metrics.contentInset + metrics.unit;
    auto *layout = new QVBoxLayout(&dialog);
    layout->setContentsMargins(inset, inset, inset, inset);
    layout->setSpacing(metrics.sectionGap);
    auto *title = smallthingz::plainTextNote(heading);
    auto font = title->font();
    font.setWeight(QFont::DemiBold);
    if (font.pointSizeF() > 0) font.setPointSizeF(font.pointSizeF() * 1.2);
    else font.setPixelSize(qRound(font.pixelSize() * 1.2));
    title->setFont(font);
    layout->addWidget(title);
    layout->addWidget(smallthingz::plainTextNote(message));
    if (!detail.isEmpty()) {
        auto *context = new smallthingz::WrappedSelectableText;
        context->setPlainText(detail);
        layout->addWidget(context);
    }

    auto *buttons = new QHBoxLayout;
    buttons->addStretch();
    auto *cancel = new QPushButton("Cancel");
    cancel->setFlat(true);
    buttons->addWidget(cancel);
    auto *accept = new QPushButton(action);
    buttons->addWidget(accept);
    accept->setAutoDefault(false);
    accept->setProperty("smallthingzPrimary", true);
    auto palette = dialog.palette();
    palette.setColor(QPalette::WindowText, destructive ? QColor("#b32635") : palette.highlight().color().darker(125));
    palette.setColor(QPalette::Base, destructive ? QColor(Qt::white) : palette.highlightedText().color());
    accept->setPalette(palette);
    layout->addSpacing(metrics.unit);
    layout->addLayout(buttons);
    QObject::connect(accept, &QPushButton::clicked, &dialog, &QDialog::accept);
    QObject::connect(cancel, &QPushButton::clicked, &dialog, &QDialog::reject);
    cancel->setDefault(true);
    cancel->setFocus();
    const int width = qMax(dialog.minimumSizeHint().width(), 25 * dialog.fontMetrics().lineSpacing());
    dialog.resize(width, layout->totalHeightForWidth(width));
    return dialog.exec() == QDialog::Accepted;
}
