package com.gitbeam.android;

import android.content.Context;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.core.widget.TextViewCompat;

/** Small helpers for the Material 3 screens. */
final class Ui {

    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final Context context;

    Ui(Context context) {
        this.context = context;
    }

    /** 8dp grid conversion. */
    int dp(float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    int color(int res) {
        return context.getColor(res);
    }

    /** Resolves a colour held by the current Material theme (for example colorOnSurface). */
    int attr(int attrRes) {
        TypedValue value = new TypedValue();
        if (!context.getTheme().resolveAttribute(attrRes, value, true)) {
            return color(R.color.md_on_surface);
        }
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return value.data;
        }
        return context.getColor(value.resourceId);
    }

    /** Resolves a themed drawable such as selectableItemBackground. */
    android.graphics.drawable.Drawable attrDrawable(int attrRes) {
        TypedValue value = new TypedValue();
        context.getTheme().resolveAttribute(attrRes, value, true);
        return context.getDrawable(value.resourceId);
    }

    /** Applies an M3 type scale token such as TextAppearance_Material3_BodyMedium. */
    void appearance(TextView view, int styleRes) {
        TextViewCompat.setTextAppearance(view, styleRes);
    }
}
