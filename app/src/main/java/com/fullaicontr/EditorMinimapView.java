package com.fullaicontr;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;

/** Small bounded source overview with click-to-navigate and a visible-viewport marker. */
final class EditorMinimapView extends View {
    private static final int MAX_BARS = 400;
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint viewportPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String text = "";
    private float[] bars = new float[]{0f};
    private EditText editor;

    EditorMinimapView(Context context) { super(context); init(); }
    EditorMinimapView(Context context, AttributeSet attrs) { super(context, attrs); init(); }

    private void init() {
        setBackgroundColor(0x11000000);
        barPaint.setColor(0xff738096);
        viewportPaint.setColor(0x5580aaff);
        setContentDescription("Code-Minimap; tippen zum Navigieren");
    }

    void setText(String value) {
        text = value == null ? "" : value;
        bars = EditorMinimapModel.bars(text, MAX_BARS);
        invalidate();
    }

    void attachEditor(EditText value) {
        editor = value;
        invalidate();
    }

    void updateViewport() { invalidate(); }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bars.length == 0 || getWidth() <= 0 || getHeight() <= 0) return;
        float step = (float) getHeight() / bars.length;
        float xRight = getWidth() - getPaddingRight();
        for (int i = 0; i < bars.length; i++) {
            if (bars[i] <= 0f) continue;
            float y = i * step + Math.max(0.5f, step * 0.18f);
            float width = Math.max(1f, (getWidth() - getPaddingLeft() - getPaddingRight()) * bars[i]);
            canvas.drawRect(xRight - width, y, xRight, Math.max(y + 1f, (i + 1) * step), barPaint);
        }
        if (editor != null && editor.getLayout() != null) {
            int contentHeight = Math.max(1, editor.getLayout().getHeight());
            float top = (float) getHeight() * editor.getScrollY() / contentHeight;
            float visible = Math.max(4f, (float) getHeight() * editor.getHeight() / contentHeight);
            canvas.drawRect(0, top, getWidth(), Math.min(getHeight(), top + visible), viewportPaint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_UP || editor == null || getHeight() <= 0) return true;
        int line = EditorMinimapModel.lineForY(event.getY(), getHeight(),
                EditorMinimapModel.lineCount(text));
        int offset = EditorLineNumbers.offsetForLine(text, line + 1);
        if (offset >= 0) {
            editor.requestFocus();
            editor.setSelection(offset);
            if (editor.getLayout() != null) {
                int layoutLine = editor.getLayout().getLineForOffset(offset);
                editor.scrollTo(0, editor.getLayout().getLineTop(layoutLine));
            }
        }
        return true;
    }
}
