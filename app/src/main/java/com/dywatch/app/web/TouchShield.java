package com.dywatch.app.web;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.FrameLayout;

/**
 * 无头 WebView 触摸拦截容器。
 *
 * 消费全部触摸事件但不改变子视图的布局测量与可见性状态，
 * 避免后台挂载的 WebView 误接收穿透点击。
 */
public final class TouchShield extends FrameLayout {

    public TouchShield(Context context) {
        super(context);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        return true;
    }
}
