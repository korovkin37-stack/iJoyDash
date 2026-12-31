package com.vinnineo.ijoydash;

import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;

import org.xmlpull.v1.XmlPullParser;

/** Обычный GradientDrawable с явно заданными ролями заливки и рамки. */
public final class PaletteShape extends GradientDrawable {
    public PaletteShape() {}

    @Override public void inflate(Resources res, XmlPullParser parser, AttributeSet attrs, Resources.Theme theme) {
        TypedArray values = res.obtainAttributes(attrs, R.styleable.PaletteShape);
        try {
            setCornerRadius(values.getDimension(R.styleable.PaletteShape_android_radius, 0));
            setColor(resolveColor(values, R.styleable.PaletteShape_paletteFill));
            setStroke(values.getDimensionPixelSize(R.styleable.PaletteShape_paletteStrokeWidth, 0),
                    resolveColor(values, R.styleable.PaletteShape_paletteStroke));
        } finally {
            values.recycle();
        }
    }

    private static int resolveColor(TypedArray values, int index) {
        Palette palette = Palette.get();
        int resource = values.getResourceId(index, 0);
        int source = values.getColor(index, Color.TRANSPARENT);
        int themed;
        if (resource == R.color.panel) themed = palette.panel;
        else if (resource == R.color.panel2) themed = palette.panel2;
        else if (resource == R.color.line) themed = palette.line;
        else if (resource == R.color.cyan) themed = palette.cyan;
        else return source;
        return (source & 0xFF000000) | (themed & 0x00FFFFFF);
    }

    // Активная палитра не входит в ключ кэша Android. Следующая инфляция должна
    // заново прочитать её, а не взять готовую фигуру из предыдущей темы.
    @Override public ConstantState getConstantState() { return null; }
}
