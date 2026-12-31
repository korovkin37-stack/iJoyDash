package com.vinnineo.ijoydash;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

/** Общая карточка графика для текущей и завершённой поездки. */
public final class ChartPanel extends LinearLayout {
    private final ChartView chart;
    private final ChartScrollBar scrollBar;
    private final TextView subtitle;
    private final RadioGroup range;
    private final int recentId = View.generateViewId();
    private final int wholeId = View.generateViewId();

    public ChartPanel(Context context) { this(context, null, false); }

    public ChartPanel(Context context, AttributeSet attrs) { this(context, attrs, true); }

    private ChartPanel(Context context, AttributeSet attrs, boolean live) {
        super(context, attrs);
        Palette colors = Palette.get();
        setOrientation(VERTICAL);
        setPadding(dp(12), dp(8), dp(12), dp(8));
        setBackground(DashUi.surface(context, colors.panel, colors.line, 12));

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout headings = new LinearLayout(context);
        headings.setOrientation(VERTICAL);
        TextView title = DashUi.text(context, "Скорость, км/ч", 16, colors.text, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        headings.addView(title);
        subtitle = DashUi.text(context, "", 12, colors.dim, false);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        subtitle.setVisibility(GONE);
        headings.addView(subtitle);
        header.addView(headings, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));

        range = new RadioGroup(context);
        range.setOrientation(HORIZONTAL);
        range.setBackground(DashUi.surface(context, colors.bg, colors.line, 8));
        range.setPadding(dp(3), dp(3), dp(3), dp(3));
        addRangeOption(recentId, "10 мин", colors);
        addRangeOption(wholeId, "Вся поездка", colors);
        range.check(recentId);
        LayoutParams rangeParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        rangeParams.setMarginStart(dp(6));
        header.addView(range, rangeParams);
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        chart = new ChartView(context);
        chart.setData(java.util.Collections.emptyList(), java.util.Collections.emptyList(), null, 0, live);
        chart.setContentDescription("График скорости, километры в час");
        addView(chart, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        scrollBar = new ChartScrollBar(context);
        scrollBar.setChartView(chart);
        chart.setOnPan(this::refreshScroll);
        scrollBar.setContentDescription("Прокрутка графика");
        addView(scrollBar, new LayoutParams(LayoutParams.MATCH_PARENT, dp(24)));

        LinearLayout legend = new LinearLayout(context);
        legend.setGravity(Gravity.CENTER_VERTICAL);
        addLegend(legend, "Покой", colors.idle);
        addLegend(legend, "Тяга", colors.amber);
        addLegend(legend, "Рекуперация", colors.mint);
        addView(legend, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        range.setOnCheckedChangeListener((group, id) -> chart.setShowWhole(id == wholeId));
        refreshScroll();
    }

    private void addRangeOption(int id, String label, Palette colors) {
        RadioButton option = new RadioButton(getContext());
        option.setId(id);
        option.setText(label);
        option.setTextSize(12);
        option.setSingleLine(true);
        option.setAllCaps(false);
        option.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        option.setGravity(Gravity.CENTER);
        option.setButtonDrawable((android.graphics.drawable.Drawable) null);
        option.setPadding(dp(7), 0, dp(7), 0);
        option.setBackgroundTintList(null);
        int[] selected = {android.R.attr.state_checked};
        int selectedText = Color.luminance(colors.cyan) > 0.179f ? Color.BLACK : Color.WHITE;
        option.setTextColor(new ColorStateList(new int[][]{selected, {}}, new int[]{selectedText, colors.text}));
        StateListDrawable tab = new StateListDrawable();
        tab.addState(new int[]{android.R.attr.state_checked, android.R.attr.state_focused},
                DashUi.surface(getContext(), colors.cyan, selectedText, 5));
        tab.addState(selected, DashUi.surface(getContext(), colors.cyan, 0, 5));
        tab.addState(new int[]{android.R.attr.state_focused}, DashUi.surface(getContext(), colors.panel2, colors.cyan, 5));
        tab.addState(new int[]{}, DashUi.surface(getContext(), colors.bg, 0, 5));
        option.setBackground(tab);
        range.addView(option, new RadioGroup.LayoutParams(LayoutParams.WRAP_CONTENT, dp(42)));
    }

    private void addLegend(LinearLayout row, String label, int color) {
        View mark = new View(getContext());
        mark.setBackground(DashUi.surface(getContext(), color, 0, 2));
        LayoutParams markParams = new LayoutParams(dp(12), dp(3));
        markParams.setMarginEnd(dp(5));
        row.addView(mark, markParams);
        TextView text = DashUi.text(getContext(), label, 12, Palette.get().dim, false);
        LayoutParams textParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        textParams.setMarginEnd(dp(9));
        row.addView(text, textParams);
    }

    void showWhole(boolean selected) {
        range.check(selected ? wholeId : recentId);
    }

    ChartView chart() { return chart; }
    boolean showsWholeTrip() { return range.getCheckedRadioButtonId() == wholeId; }

    void refreshScroll() {
        scrollBar.setVisibility(chart.panMax() > 0 ? VISIBLE : GONE);
        scrollBar.invalidate();
    }

    void setSubtitle(String text) {
        if (!TextUtils.equals(subtitle.getText(), text)) subtitle.setText(text);
        subtitle.setVisibility(text.isEmpty() ? GONE : VISIBLE);
    }

    private int dp(int value) { return DashUi.dp(getContext(), value); }
}
