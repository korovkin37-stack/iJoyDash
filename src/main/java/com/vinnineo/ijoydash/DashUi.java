package com.vinnineo.ijoydash;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.TextView;

/** Общие элементы главной и журнала с цветами активной темы. */
final class DashUi {
    private DashUi() {}

    static int dp(Context context, int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    static GradientDrawable surface(Context context, int color, int line, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(context, radius));
        shape.setColor(color);
        if (line != 0) shape.setStroke(dp(context, 1), line);
        return shape;
    }

    static StateListDrawable selectable(Context context, boolean outlined) {
        Palette palette = Palette.get();
        int fill = outlined ? palette.panel : Color.TRANSPARENT;
        int border = outlined ? palette.line : 0;
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_pressed},
                surface(context, palette.panel2, palette.cyan, 9));
        background.addState(new int[]{android.R.attr.state_focused},
                surface(context, palette.panel2, palette.cyan, 9));
        background.addState(new int[]{android.R.attr.state_selected},
                surface(context, palette.panel2, outlined ? palette.line : 0, 9));
        background.addState(new int[]{}, surface(context, fill, border, 9));
        return background;
    }

    static TextView text(Context context, CharSequence label, int size, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    static Button button(Context context, String label, boolean outlined) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTextColor(Palette.get().text);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setLetterSpacing(0);
        button.setGravity(Gravity.CENTER);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(context, 44));
        button.setPadding(dp(context, 8), 0, dp(context, 8), 0);
        button.setBackgroundTintList(null);
        button.setStateListAnimator(null);
        button.setBackground(selectable(context, outlined));
        return button;
    }
}
