package app.lexiflow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import app.lexiflow.R;
import app.lexiflow.data.MasteryState;

final class MasteryRing extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final MasteryDisplay display;
    private final int accent;
    private final int track;
    private final float stroke;

    MasteryRing(Context context) { this(context,MasteryState.EMPTY); }

    MasteryRing(Context context,MasteryState state) {
        super(context);
        display = MasteryDisplay.from(state);
        accent = context.getColor(switch (display.band()) {
            case RED -> R.color.quiz_wrong;
            case YELLOW -> R.color.mastery_yellow;
            case GREEN -> R.color.quiz_correct;
        });
        track = context.getColor(R.color.editorial_divider);
        stroke = getResources().getDimension(R.dimen.mastery_stroke);
        paint.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription(context.getString(R.string.mastery_accessibility,
                Math.round(display.score()*100f/MasteryState.THRESHOLD)));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float x = getWidth()/2f;
        float y = getHeight()/2f;
        float radius = Math.min(x,y) - stroke;
        paint.setStrokeWidth(stroke);
        paint.setColor(track);
        canvas.drawCircle(x,y,radius,paint);
        paint.setColor(accent);
        if (display.score() == 0) {
            paint.setStrokeWidth(stroke/3);
            canvas.drawCircle(x,y,radius+stroke/2,paint);
        } else {
            canvas.drawArc(x-radius,y-radius,x+radius,y+radius,-90,
                    360f*display.score()/MasteryState.THRESHOLD,false,paint);
        }
    }
}
