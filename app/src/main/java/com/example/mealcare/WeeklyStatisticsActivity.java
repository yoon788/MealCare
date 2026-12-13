package com.example.mealcare;

import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.mealcare.data.MealRecordRepository;
import com.example.mealcare.data.MedicationRecordRepository;
import com.example.mealcare.data.RecordStatistics;
import com.example.mealcare.data.model.MealRecord;
import com.example.mealcare.data.model.MedicationRecord;
import com.example.mealcare.databinding.Screen13WeeklyStatisticsBinding;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 주간 통계: 월~일 한 주의 식사·복약 기록을 요일별 표와 횟수로 보여줌
public class WeeklyStatisticsActivity extends AppCompatActivity {

    private static final String[] DAY_NAMES = {"월", "화", "수", "목", "금", "토", "일"};

    private Screen13WeeklyStatisticsBinding b;
    private String patientUid;
    private boolean guardian;
    private Calendar monday;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = Screen13WeeklyStatisticsBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        String uid = getIntent().getStringExtra("patientUid");
        guardian = uid != null;
        patientUid = guardian ? uid : FirebaseAuth.getInstance().getUid();

        Calendar start = Calendar.getInstance();
        start.setTimeInMillis(getIntent().getLongExtra("date", start.getTimeInMillis()));
        monday = DailyRecordActivity.mondayOf(start);

        b.btnBack.setOnClickListener(v -> finish());
        b.btnPrevWeek.setOnClickListener(v -> moveWeek(-7));
        b.btnNextWeek.setOnClickListener(v -> moveWeek(7));

        b.navHome.setOnClickListener(v -> BottomNav.goHome(this, guardian));
        b.navMedication.setOnClickListener(v -> BottomNav.goMedication(this, guardian));
        b.navCommunity.setOnClickListener(v -> BottomNav.goCommunity(this));
        b.navRecord.setOnClickListener(v -> finish());   // 일일 기록 화면으로 돌아감

        loadWeek();
    }

    private void moveWeek(int days) {
        monday.add(Calendar.DATE, days);
        loadWeek();
    }

    private void loadWeek() {
        Calendar sunday = (Calendar) monday.clone();
        sunday.add(Calendar.DATE, 6);
        String start = DailyRecordActivity.dateKey(monday);
        String end = DailyRecordActivity.dateKey(sunday);
        SimpleDateFormat f = new SimpleDateFormat("yyyy.MM.dd", Locale.KOREA);
        b.tvWeekRange.setText(f.format(monday.getTime()) + " – " + f.format(sunday.getTime()));

        // 통계는 오늘까지만 셈 (앞으로 남은 일정이 미확인으로 잡히지 않게)
        String today = DailyRecordActivity.dateKey(Calendar.getInstance());
        String statEnd = end.compareTo(today) > 0 ? today : end;
        boolean future = start.compareTo(today) > 0;

        MealRecordRepository meals = new MealRecordRepository(patientUid);
        MedicationRecordRepository meds = new MedicationRecordRepository(patientUid);
        Tasks.whenAllSuccess(
                        meals.getRecords(start, end),
                        meds.getRecords(start, end),
                        future ? Tasks.forResult(null) : meals.getStatistics(start, statEnd),
                        future ? Tasks.forResult(null) : meds.getStatistics(start, statEnd),
                        FirebaseFirestore.getInstance().collection("patients").document(patientUid)
                                .collection("mealPlans").whereEqualTo("status", "active").get())
                .addOnSuccessListener(r -> {
                    if (!start.equals(DailyRecordActivity.dateKey(monday))) return;
                    showWeek((List<MealRecord>) r.get(0), (List<MedicationRecord>) r.get(1),
                            (RecordStatistics) r.get(2), (RecordStatistics) r.get(3),
                            ((QuerySnapshot) r.get(4)).size());
                })
                .addOnFailureListener(e -> {
                    Log.e("WeeklyStatistics", "통계 불러오기 실패", e);
                    Toast.makeText(this, "기록을 불러오지 못했어요.", Toast.LENGTH_SHORT).show();
                });
    }

    private void showWeek(List<MealRecord> mealRecords, List<MedicationRecord> medRecords,
                          RecordStatistics mealStats, RecordStatistics medStats, int mealsPerDay) {
        // 날짜별 ●(완료) ○(결식·미복용)
        Map<String, StringBuilder> mealDots = new HashMap<>();
        Map<String, StringBuilder> medDots = new HashMap<>();
        Map<String, Integer> mealDone = new HashMap<>();
        for (MealRecord r : mealRecords) {
            if ("completed".equals(r.getStatus())) {
                dots(mealDots, r.getScheduleDate()).append("●");
                mealDone.put(r.getScheduleDate(), mealDone.getOrDefault(r.getScheduleDate(), 0) + 1);
            } else if ("skipped".equals(r.getStatus())) {
                dots(mealDots, r.getScheduleDate()).append("○");
            }
        }
        for (MedicationRecord r : medRecords) {
            if ("taken".equals(r.getStatus())) dots(medDots, r.getScheduleDate()).append("●");
            else if ("notTaken".equals(r.getStatus())) dots(medDots, r.getScheduleDate()).append("○");
        }

        b.weekTable.removeAllViews();
        b.rateList.removeAllViews();
        Calendar day = (Calendar) monday.clone();
        for (int i = 0; i < 7; i++) {
            String key = DailyRecordActivity.dateKey(day);
            addTableRow(DAY_NAMES[i] + "  " + day.get(Calendar.DAY_OF_MONTH) + "일",
                    text(mealDots.get(key)), text(medDots.get(key)));

            int done = mealDone.getOrDefault(key, 0);
            int rate = mealsPerDay == 0 ? 0 : Math.min(100, done * 100 / mealsPerDay);
            addRateRow(DAY_NAMES[i], rate);
            day.add(Calendar.DATE, 1);
        }

        b.tvMealDone.setText(count(mealStats == null ? 0 : mealStats.getCompletedCount()));
        b.tvMedDone.setText(count(medStats == null ? 0 : medStats.getCompletedCount()));
        b.tvMealSuccess.setText(count(mealStats == null ? 0 : mealStats.getCompletedCount()));
        b.tvMealSkip.setText(count(mealStats == null ? 0 : mealStats.getMissedCount()));
        b.tvMedTaken.setText(count(medStats == null ? 0 : medStats.getCompletedCount()));
        b.tvMedUnconfirmed.setText(count(medStats == null ? 0 : medStats.getUnconfirmedCount()));
    }

    private void addTableRow(String day, String meal, String med) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 10, 0, 10);
        row.addView(cell(day, 0, R.color.mc_text));
        row.addView(cell(meal, dp(96), R.color.mc_primary));
        row.addView(cell(med, dp(96), R.color.mc_primary));
        b.weekTable.addView(row);
    }

    private TextView cell(String text, int width, int colorRes) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(ContextCompat.getColor(this, colorRes));
        tv.setGravity(width == 0 ? Gravity.START : Gravity.CENTER);
        tv.setLayoutParams(width == 0
                ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1)
                : new LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT));
        return tv;
    }

    private void addRateRow(String day, int rate) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 6, 0, 6);

        TextView name = cell(day, dp(35), R.color.mc_text);
        name.setGravity(Gravity.START);

        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(rate);
        bar.setProgressTintList(ContextCompat.getColorStateList(this, R.color.mc_primary));
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, dp(9), 1));

        TextView pct = cell(rate + "%", dp(48), R.color.mc_muted);
        pct.setGravity(Gravity.END);

        row.addView(name);
        row.addView(bar);
        row.addView(pct);
        b.rateList.addView(row);
    }

    private StringBuilder dots(Map<String, StringBuilder> map, String date) {
        if (!map.containsKey(date)) map.put(date, new StringBuilder());
        return map.get(date);
    }

    private String text(StringBuilder sb) {
        return sb == null || sb.length() == 0 ? "-" : sb.toString();
    }

    private String count(long n) {
        return n + "회";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
