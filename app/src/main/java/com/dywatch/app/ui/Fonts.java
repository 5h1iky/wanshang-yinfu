package com.dywatch.app.ui;

// 正文阅读面字号缩放工具：仅作用于聊天、评论、标题与输入框等正文视图，保持页头与按钮等框架尺寸稳定。

import android.widget.EditText;
import android.widget.TextView;

public final class Fonts {

    private Fonts() {}

    /** 单个正文视图：按 fontScale 放大其字号（基准取自 dimens 的 sp 值） */
    public static void scale(TextView tv, int baseDimenRes) {
        if (tv == null) return;
        float basePx = tv.getResources().getDimension(baseDimenRes);
        float f = Settings.fontScale(tv.getContext());
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, basePx * f);
    }

    /** 输入框同款（EditText 是 TextView 子类，语义一致） */
    public static void scale(EditText et, int baseDimenRes) {
        scale((TextView) et, baseDimenRes);
    }
}
