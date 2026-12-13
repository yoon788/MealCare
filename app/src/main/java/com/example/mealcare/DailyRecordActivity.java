package com.example.mealcare;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.mealcare.data.MealRecordRepository;
import com.example.mealcare.data.MedicationRecordRepository;
import com.example.mealcare.data.model.MealRecord;
import com.example.mealcare.data.model.MedicationRecord;
import com.example.mealcare.databinding.Screen12DailyRecordBinding;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

// 일일 기록 화면: 주간 달력에서 날짜를 고르면 그날의 식사·복약 기록을 보여줌
// 보호자가 열면 patientUid로 연결된 환자의 기록을 봄 (조회 권한 필요)
public class DailyRecordActivity extends AppCompatActivity {

    private static final String[] DAY_NAMES = {"월", "화", "수", "목", "금", "토", "일"};

    private Screen12DailyRecordBinding b;
    private String patientUid;
    private boolean guardian;
    private final Calendar selected = Calendar.getInstance();
    private String filter = "all";   // all / meal / med
    private final List<String[]> rows = new ArrayList<>();   // {시각, 종류, 제목, 설명, 상태}

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = Screen12DailyRecordBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        String uid = getIntent().getStringExtra("patientUid");
        guardian = uid != null;
        patientUid = guardian ? uid : FirebaseAuth.getInstance().getUid();

        b.btnBack.setOnClickListener(v -> finish());
        b.btnWeekly.setOnClickListener(v -> {
            Intent intent = new Intent(this, WeeklyStatisticsActivity.class);
            if (guardian) intent.putExtra("patientUid", patientUid);
            intent.putExtra("date", selected.getTimeInMillis());
            startActivity(intent);
        });
        b.btnPrevWeek.setOnClickListener(v -> moveDays(-7));
        b.btnNextWeek.setOnClickListener(v -> moveDays(7));
        b.chipAll.setOnClickListener(v -> setFilter("all"));
        b.chipMeal.setOnClickListener(v -> setFilter("meal"));
        b.chipMed.setOnClickListener(v -> setFilter("med"));

        // 기록은 복약 관리 화면에서 함 (보호자는 홈의 대리 기록 사용)
        if (guardian) b.btnAddRecord.setVisibility(View.GONE);
        b.btnAddRecord.setOnClickListener(v -> BottomNav.goMedication(this, false));

        b.navHome.setOnClickListener(v -> BottomNav.goHome(this, guardian));
        b.navMedication.setOnClickListener(v -> BottomNav.goMedication(this, guardian));
        b.navCommunity.setOnClickListener(v -> BottomNav.goCommunity(this));
    }

    @Override
    protected void onResume() {
        super.onResume();
        drawWeek();
        loadDay();
    }

    private void moveDays(int days) {
        selected.add(Calendar.DATE, days);
        drawWeek();
        loadDay();
    }

    // ---------- 주간 달력 ----------

    private void drawWeek() {
        b.tvMonth.setText(new SimpleDateFormat("yyyy년 M월", Locale.KOREA).format(selected.getTime()));
        b.weekStrip.removeAllViews();

        Calendar day = mondayOf(selected);
        String today = dateKey(Calendar.getInstance());
        for (int i = 0; i < 7; i++) {
            boolean isSelected = dateKey(day).equals(dateKey(selected));
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(4, 10, 4, 10);
            if (isSelected) cell.setBackgroundResource(R.drawable.mc_chip_mint);
            cell.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

            TextView name = new TextView(this);
            name.setText(DAY_NAMES[i]);
            name.setTextSize(10);
            name.setGravity(Gravity.CENTER);
            name.setTextColor(color(R.color.mc_muted));

            TextView num = new TextView(this);
            num.setText(String.valueOf(day.get(Calendar.DAY_OF_MONTH)));
            num.setTextSize(13);
            num.setGravity(Gravity.CENTER);
            num.setTextColor(color(isSelected ? R.color.mc_primary : R.color.mc_text));
            if (isSelected || dateKey(day).equals(today)) num.setTypeface(null, android.graphics.Typeface.BOLD);

            cell.addView(name);
            cell.addView(num);
            long millis = day.getTimeInMillis();
            cell.setOnClickListener(v -> {
                selected.setTimeInMillis(millis);
                drawWeek();
                loadDay();
            });
            b.weekStrip.addView(cell);
            day.add(Calendar.DATE, 1);
        }
    }

    // ---------- 선택한 날짜의 기록 ----------

    private void loadDay() {
        String date = dateKey(selected);
        b.tvSelectedDate.setText(new SimpleDateFormat("M월 d일 EEEE", Locale.KOREA).format(selected.getTime()));

        Tasks.whenAllSuccess(
                        new MealRecordRepository(patientUid).getRecords(date),
                        new MedicationRecordRepository(patientUid).getRecords(date))
                .addOnSuccessListener(results -> {
                    if (!date.equals(dateKey(selected))) return;   // 그사이 다른 날짜를 눌렀으면 무시
                    rows.clear();
                    for (MealRecord r : (List<MealRecord>) results.get(0)) addMealRow(r);
                    for (MedicationRecord r : (List<MedicationRecord>) results.get(1)) addMedRow(r);
                    Collections.sort(rows, (x, y) -> x[0].compareTo(y[0]));
                    showRows();
                })
                .addOnFailureListener(e -> {
                    Log.e("DailyRecord", "기록 불러오기 실패", e);
                    rows.clear();
                    showRows();
                    b.tvEmpty.setText("기록을 불러오지 못했어요. 보호자는 환자가 허락한 기록만 볼 수 있어요.");
                });
    }

    private void addMealRow(MealRecord r) {
        String name = mealName(r.getMealSnapshot() != null ? (String) r.getMealSnapshot().get("mealType") : null) + " 식사";
        if ("completed".equals(r.getStatus())) {
            String time = toTime(r.getCompletedAt() != null ? r.getCompletedAt() : r.getScheduledAt());
            rows.add(new String[]{time, "meal", name, time + " · 식사 완료", "완료"});
        } else if ("skipped".equals(r.getStatus())) {
            String time = toTime(r.getScheduledAt());
            rows.add(new String[]{time, "meal", name, "예정 " + time + " · 식사를 걸렀어요", "결식"});
        }
    }

    private void addMedRow(MedicationRecord r) {
        Object drug = r.getDoseSnapshot() != null ? r.getDoseSnapshot().get("drugName") : null;
        String name = (drug != null ? drug : "약") + " 복약";
        String by = r.getCreatedByUid() != null && !r.getCreatedByUid().equals(r.getPatientUid()) ? " (보호자 기록)" : "";
        if ("taken".equals(r.getStatus())) {
            String time = toTime(r.getTakenAt() != null ? r.getTakenAt() : r.getScheduledAt());
            rows.add(new String[]{time, "med", name, time + " · 복용 완료" + by, "완료"});
        } else if ("notTaken".equals(r.getStatus())) {
            String time = toTime(r.getScheduledAt());
            rows.add(new String[]{time, "med", name, "예정 " + time + " · 미복용" + by, "미복용"});
        }
    }

    private void showRows() {
        b.recordList.removeAllViews();
        int count = 0;
        for (String[] r : rows) {
            if (!"all".equals(filter) && !filter.equals(r[1])) continue;
            count++;
            View row = getLayoutInflater().inflate(R.layout.item_home_schedule, b.recordList, false);
            ((ImageView) row.findViewById(R.id.ivIcon)).setImageResource("meal".equals(r[1]) ? R.drawable.mc_ic_clock : R.drawable.mc_ic_pill);
            ((TextView) row.findViewById(R.id.tvTitle)).setText(r[2]);
            ((TextView) row.findViewById(R.id.tvSub)).setText(r[3]);
            TextView chip = row.findViewById(R.id.tvStatus);
            chip.setText(r[4]);
            boolean done = "완료".equals(r[4]);
            chip.setBackgroundResource(done ? R.drawable.mc_chip_mint : R.drawable.mc_chip_amber);
            chip.setTextColor(color(done ? R.color.mc_primary : R.color.mc_amber));
            b.recordList.addView(row);
        }
        b.tvRecordCount.setText("기록 " + count + "개");
        b.tvEmpty.setText("이 날짜에는 기록이 없어요.");
        b.tvEmpty.setVisibility(count == 0 ? View.VISIBLE : View.GONE);
    }

    private void setFilter(String f) {
        filter = f;
        styleChip(b.chipAll, "all".equals(f));
        styleChip(b.chipMeal, "meal".equals(f));
        styleChip(b.chipMed, "med".equals(f));
        showRows();
    }

    private void styleChip(TextView chip, boolean on) {
        chip.setBackgroundResource(on ? R.drawable.mc_chip_mint : R.drawable.mc_chip_gray);
        chip.setTextColor(color(on ? R.color.mc_primary : R.color.mc_muted));
    }

    // ---------- 날짜 도우미 ----------

    static Calendar mondayOf(Calendar c) {
        Calendar m = (Calendar) c.clone();
        int offset = (m.get(Calendar.DAY_OF_WEEK) + 5) % 7;   // 월요일 0 ~ 일요일 6
        m.add(Calendar.DATE, -offset);
        return m;
    }

    static String dateKey(Calendar c) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(c.getTime());
    }

    static String mealName(String type) {
        if ("breakfast".equals(type)) return "아침";
        if ("lunch".equals(type)) return "점심";
        if ("dinner".equals(type)) return "저녁";
        return "";
    }

    private String toTime(Timestamp t) {
        return t != null ? new SimpleDateFormat("HH:mm", Locale.KOREA).format(t.toDate()) : "--:--";
    }

    private int color(int res) {
        return ContextCompat.getColor(this, res);
    }
}
