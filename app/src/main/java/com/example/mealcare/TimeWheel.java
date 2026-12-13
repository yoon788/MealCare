package com.example.mealcare;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Locale;

// 알람 앱처럼 시·분을 위아래로 굴려서 고르는 시간 선택창
public class TimeWheel {

    public interface OnPicked {
        void onPicked(String hhmm);
    }

    // current: 처음에 보여줄 시각 "HH:mm" (null이면 12:00)
    public static void show(Context context, String title, String current, OnPicked listener) {
        int hour = 12, minute = 0;
        if (current != null && current.matches("\\d{1,2}:\\d{2}")) {
            String[] p = current.split(":");
            hour = Integer.parseInt(p[0]);
            minute = Integer.parseInt(p[1]);
        }

        NumberPicker hourWheel = wheel(context, 23, hour);
        NumberPicker minuteWheel = wheel(context, 59, minute);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, 32, 0, 8);
        row.addView(hourWheel);
        row.addView(label(context, "시"));
        row.addView(minuteWheel);
        row.addView(label(context, "분"));

        new MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setView(row)
                .setPositiveButton("확인", (dialog, which) -> listener.onPicked(
                        String.format(Locale.KOREA, "%02d:%02d", hourWheel.getValue(), minuteWheel.getValue())))
                .setNegativeButton("취소", null)
                .show();
    }

    private static NumberPicker wheel(Context context, int max, int value) {
        String[] labels = new String[max + 1];
        for (int i = 0; i <= max; i++) labels[i] = String.format(Locale.KOREA, "%02d", i);

        NumberPicker picker = new NumberPicker(context);
        picker.setMinValue(0);
        picker.setMaxValue(max);
        picker.setDisplayedValues(labels);   // 0 → "00"처럼 두 자리로 표시
        picker.setValue(value);
        picker.setWrapSelectorWheel(true);   // 59 다음에 00으로 이어짐
        picker.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);   // 키보드 안 뜨게
        return picker;
    }

    private static TextView label(Context context, String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(16);
        tv.setPadding(12, 0, 28, 0);
        return tv;
    }
}
