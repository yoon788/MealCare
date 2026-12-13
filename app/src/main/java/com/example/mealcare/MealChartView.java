package com.example.mealcare;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// 주간 식사 시간 그래프: 끼니별 예정 시각(점선)과 요일별 실제 식사 시각(점)
public class MealChartView extends View {

    public static class Meal {
        String name;
        int planned;   // 예정 시각 (분)
        int color;

        public Meal(String name, int planned, int color) {
            this.name = name;
            this.planned = planned;
            this.color = color;
        }
    }

    public static class Dot {
        int day;       // 0 = 월요일 ~ 6 = 일요일
        int meal;      // meals 목록의 순서
        int minutes;   // 실제 식사 시각 (결식이면 예정 시각)
        boolean skipped;

        public Dot(int day, int meal, int minutes, boolean skipped) {
            this.day = day;
            this.meal = meal;
            this.minutes = minutes;
            this.skipped = skipped;
        }
    }

    private static final String[] DAYS = {"월", "화", "수", "목", "금", "토", "일"};
    private final List<Meal> meals = new ArrayList<>();
    private final List<Dot> dots = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    public MealChartView(Context context) {
        this(context, null);
    }

    public MealChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
    }

    public void setData(List<Meal> newMeals, List<Dot> newDots) {
        meals.clear();
        meals.addAll(newMeals);
        dots.clear();
        dots.addAll(newDots);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = 38 * dp, right = getWidth() - 6 * dp, top = 10 * dp, bottom = getHeight() - 20 * dp;
        int gray = Color.parseColor("#71857B");

        if (meals.isEmpty()) {
            paint.setColor(gray);
            paint.setTextSize(12 * dp);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("약을 등록하면 식사 일정이 생겨요", getWidth() / 2f, getHeight() / 2f, paint);
            return;
        }

        // 세로축 범위: 가장 이른 시각 - 40분 ~ 가장 늦은 시각 + 40분
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (Meal m : meals) {
            min = Math.min(min, m.planned);
            max = Math.max(max, m.planned);
        }
        for (Dot d : dots) {
            min = Math.min(min, d.minutes);
            max = Math.max(max, d.minutes);
        }
        min -= 40;
        max += 40;
        float colW = (right - left) / 7f;

        // 요일 글자
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(gray);
        paint.setTextSize(10 * dp);
        paint.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 7; i++) {
            canvas.drawText(DAYS[i], left + colW * (i + 0.5f), getHeight() - 4 * dp, paint);
        }

        // 끼니별 예정 시각 점선 + 왼쪽 시각 글자
        Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
        dash.setStyle(Paint.Style.STROKE);
        dash.setStrokeWidth(1.2f * dp);
        dash.setPathEffect(new DashPathEffect(new float[]{4 * dp, 4 * dp}, 0));
        paint.setTextAlign(Paint.Align.LEFT);
        for (Meal m : meals) {
            float y = y(m.planned, min, max, top, bottom);
            dash.setColor(m.color);
            canvas.drawLine(left, y, right, y, dash);
            paint.setColor(gray);
            canvas.drawText(String.format(Locale.KOREA, "%02d:%02d", m.planned / 60, m.planned % 60), 0, y + 3 * dp, paint);
        }

        // 실제 식사(채운 점), 결식(빈 주황 원)
        for (Dot d : dots) {
            float x = left + colW * (d.day + 0.5f);
            float y = y(d.minutes, min, max, top, bottom);
            if (d.skipped) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.6f * dp);
                paint.setColor(Color.parseColor("#AD782C"));
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(meals.get(d.meal).color);
            }
            canvas.drawCircle(x, y, 4.5f * dp, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private float y(int minutes, int min, int max, float top, float bottom) {
        return top + (minutes - min) * (bottom - top) / (float) (max - min);
    }
}
