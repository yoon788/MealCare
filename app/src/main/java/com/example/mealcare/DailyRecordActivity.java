package com.example.mealcare;

import android.graphics.Color;
import android.graphics.Typeface;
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
import com.example.mealcare.data.model.DoseSlot;
import com.example.mealcare.data.model.MealPlan;
import com.example.mealcare.data.model.MealRecord;
import com.example.mealcare.data.model.MealScheduleEntry;
import com.example.mealcare.data.model.MedicationPlans;
import com.example.mealcare.data.model.MedicationRecord;
import com.example.mealcare.databinding.Screen12DailyRecordBinding;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// 기록 화면
// 주간: 약별 복용 O/X 표, 식사 시간 그래프(예정 vs 실제)
// 일별: 날짜를 골라 그날의 식사·복약 기록 목록
// 보호자가 열면 patientUid로 연결된 환자의 기록을 봄 (조회 권한 필요)
public class DailyRecordActivity extends AppCompatActivity {

    private static final String[] DAY_NAMES = {"월", "화", "수", "목", "금", "토", "일"};

    private Screen12DailyRecordBinding b;
    private String patientUid;
    private boolean guardian;
    private boolean weekly = true;
    private final Calendar selected = Calendar.getInstance();
    private String filter = "all";   // all / meal / med
    private final List<String[]> rows = new ArrayList<>();   // 일별 목록 {시각, 종류, 제목, 설명, 상태}

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = Screen12DailyRecordBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        String uid = getIntent().getStringExtra("patientUid");
        guardian = uid != null;
        patientUid = guardian ? uid : FirebaseAuth.getInstance().getUid();

        b.btnBack.setOnClickListener(v -> finish());
        b.tabWeekly.setOnClickListener(v -> setMode(true));
        b.tabDaily.setOnClickListener(v -> setMode(false));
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
        refresh();
    }

    private void setMode(boolean isWeekly) {
        weekly = isWeekly;
        b.tabWeekly.setBackgroundResource(weekly ? R.drawable.mc_seg_on : android.R.color.transparent);
        b.tabDaily.setBackgroundResource(weekly ? android.R.color.transparent : R.drawable.mc_seg_on);
        b.tabWeekly.setTextColor(color(weekly ? R.color.mc_white : R.color.mc_muted));
        b.tabDaily.setTextColor(color(weekly ? R.color.mc_muted : R.color.mc_white));
        b.weeklySection.setVisibility(weekly ? View.VISIBLE : View.GONE);
        b.dailySection.setVisibility(weekly ? View.GONE : View.VISIBLE);
        refresh();
    }

    private void moveDays(int days) {
        selected.add(Calendar.DATE, days);
        refresh();
    }

    private void refresh() {
        Calendar monday = mondayOf(selected);
        Calendar sunday = (Calendar) monday.clone();
        sunday.add(Calendar.DATE, 6);
        SimpleDateFormat f = new SimpleDateFormat("M월 d일", Locale.KOREA);
        b.tvWeekRange.setText(f.format(monday.getTime()) + " – " + f.format(sunday.getTime()));

        if (weekly) {
            loadWeek(monday);
        } else {
            drawWeekStrip();
            loadDay();
        }
    }

    // ================= 주간 =================

    private void loadWeek(Calendar monday) {
        Calendar sunday = (Calendar) monday.clone();
        sunday.add(Calendar.DATE, 6);
        String start = dateKey(monday), end = dateKey(sunday);
        DocumentReference patient = FirebaseFirestore.getInstance().collection("patients").document(patientUid);

        Tasks.whenAllSuccess(
                        patient.collection("medicationPlans").whereEqualTo("status", "active").get(),
                        patient.collection("mealPlans").get(),
                        new MedicationRecordRepository(patientUid).getRecords(start, end),
                        new MealRecordRepository(patientUid).getRecords(start, end))
                .addOnSuccessListener(r -> {
                    if (!weekly || !start.equals(dateKey(mondayOf(selected)))) return;   // 그사이 바뀌면 무시
                    Map<String, String> mealNames = new HashMap<>();
                    List<MealPlan> mealPlans = new ArrayList<>();
                    for (MealPlan m : ((QuerySnapshot) r.get(1)).toObjects(MealPlan.class)) {
                        if (!"active".equals(m.getStatus())) continue;
                        mealNames.put(m.getMealPlanId(), m.getMealName());
                        mealPlans.add(m);
                    }
                    showMedGrid(((QuerySnapshot) r.get(0)).toObjects(MedicationPlans.class),
                            (List<MedicationRecord>) r.get(2), mealNames, monday);
                    showMealChart(mealPlans, (List<MealRecord>) r.get(3), monday);
                })
                .addOnFailureListener(e -> {
                    Log.e("Record", "주간 기록 불러오기 실패", e);
                    b.medGrid.removeAllViews();
                    b.medGrid.addView(note("기록을 불러오지 못했어요. 보호자는 환자가 허락한 기록만 볼 수 있어요."));
                });
    }

    // 💊 약별 복용: 약·회차마다 한 줄, 월~일 칸에 O(복용) X(놓침) ·(해당 없음/아직)
    private void showMedGrid(List<MedicationPlans> plans, List<MedicationRecord> records,
                             Map<String, String> mealNames, Calendar monday) {
        Map<String, String> status = new HashMap<>();   // planId|slotId|날짜 → taken/notTaken
        for (MedicationRecord r : records) {
            status.put(r.getPlanId() + "|" + r.getSlotId() + "|" + r.getScheduleDate(), r.getStatus());
        }
        String today = dateKey(Calendar.getInstance());

        b.medGrid.removeAllViews();
        LinearLayout header = gridRow();
        header.addView(nameCell("", false));
        for (String d : DAY_NAMES) header.addView(dayCell(d));
        b.medGrid.addView(header);

        int count = 0;
        for (MedicationPlans p : plans) {
            if (p.getDoseSlots() == null) continue;
            for (DoseSlot s : p.getDoseSlots()) {
                LinearLayout row = gridRow();
                row.addView(nameCell(MedicationAlarmReceiver.shortName(p.getDrugName()) + "\n" + slotLabel(s, mealNames), true));
                Calendar day = (Calendar) monday.clone();
                for (int i = 0; i < 7; i++) {
                    String date = dateKey(day);
                    String st = status.get(p.getPlanId() + "|" + s.getSlotId() + "|" + date);
                    boolean scheduled = (s.getDaysOfWeek() == null || s.getDaysOfWeek().contains(i + 1))
                            && (p.getStartDate() == null || date.compareTo(p.getStartDate()) >= 0);
                    String mark;
                    if ("taken".equals(st)) mark = "O";
                    else if ("notTaken".equals(st)) mark = "X";
                    else if (!scheduled || date.compareTo(today) >= 0) mark = "·";   // 해당 없음, 오늘·미래
                    else mark = "X";                                                  // 지난 날 기록 없음 = 놓침
                    row.addView(markCell(mark));
                    day.add(Calendar.DATE, 1);
                }
                b.medGrid.addView(row);
                count++;
            }
        }
        if (count == 0) b.medGrid.addView(note("등록된 약이 없어요."));
    }

    private String slotLabel(DoseSlot s, Map<String, String> mealNames) {
        if ("fixed".equals(s.getTimingType())) return s.getLocalTime();
        String meal = mealNames.get(s.getMealPlanId());
        int offset = s.getOffsetMinutes() != null ? s.getOffsetMinutes() : 0;
        return (meal != null ? meal + " " : "") + (offset < 0 ? "식전" : "식후");
    }

    // 🍽 식사 시간 그래프
    private void showMealChart(List<MealPlan> mealPlans, List<MealRecord> records, Calendar monday) {
        Collections.sort(mealPlans, (x, y) -> String.valueOf(firstTime(x)).compareTo(String.valueOf(firstTime(y))));
        List<MealChartView.Meal> meals = new ArrayList<>();
        Map<String, Integer> index = new HashMap<>();
        for (MealPlan m : mealPlans) {
            String t = firstTime(m);
            if (t == null) continue;
            index.put(m.getMealPlanId(), meals.size());
            meals.add(new MealChartView.Meal(m.getMealName(), toMinutes(t), Color.parseColor(mealColor(m.getMealPlanId()))));
        }

        List<MealChartView.Dot> dots = new ArrayList<>();
        int worstDelay = 0;
        String worstText = null;
        for (MealRecord r : records) {
            Integer i = index.get(r.getMealPlanId());
            int day = dayIndex(r.getScheduleDate(), monday);
            if (i == null || day < 0 || day > 6) continue;
            if ("completed".equals(r.getStatus()) && r.getCompletedAt() != null) {
                int actual = toMinutes(new SimpleDateFormat("HH:mm", Locale.KOREA).format(r.getCompletedAt().toDate()));
                dots.add(new MealChartView.Dot(day, i, actual, false));
                int delay = actual - meals.get(i).planned;
                if (delay > worstDelay) {
                    worstDelay = delay;
                    worstText = DAY_NAMES[day] + "요일 " + meals.get(i).name;
                }
            } else if ("skipped".equals(r.getStatus())) {
                dots.add(new MealChartView.Dot(day, i, meals.get(i).planned, true));
            }
        }
        b.mealChart.setData(meals, dots);
        b.tvChartNote.setText("점선 예정 시각 · ● 실제 식사 · ○ 결식"
                + (worstText != null && worstDelay >= 10 ? "\n가장 늦은 식사: " + worstText + " (+" + worstDelay + "분)" : ""));
    }

    private String firstTime(MealPlan m) {
        List<MealScheduleEntry> s = m.getWeeklySchedule();
        return s == null || s.isEmpty() ? null : s.get(0).getLocalTime();
    }

    private String mealColor(String id) {
        if ("breakfast".equals(id)) return "#E3B65A";
        if ("lunch".equals(id)) return "#5BA889";
        if ("dinner".equals(id)) return "#7C95C9";
        return "#98A9A1";
    }

    // 표 칸 만들기
    private LinearLayout gridRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));
        return row;
    }

    private TextView nameCell(String text, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextColor(color(R.color.mc_text));
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return tv;
    }

    private TextView dayCell(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(10);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(color(R.color.mc_muted));
        tv.setLayoutParams(new LinearLayout.LayoutParams(dp(28), LinearLayout.LayoutParams.WRAP_CONTENT));
        return tv;
    }

    private TextView markCell(String mark) {
        TextView tv = new TextView(this);
        tv.setText(mark);
        tv.setTextSize(11);
        tv.setGravity(Gravity.CENTER);
        tv.setTypeface(null, Typeface.BOLD);
        if ("O".equals(mark)) {
            tv.setBackgroundResource(R.drawable.mc_dot_mint);
            tv.setTextColor(color(R.color.mc_primary));
        } else if ("X".equals(mark)) {
            tv.setBackgroundResource(R.drawable.mc_dot_amber);
            tv.setTextColor(color(R.color.mc_amber));
        } else {
            tv.setTextColor(color(R.color.mc_gray));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
        lp.setMargins(dp(3), 0, dp(3), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView note(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(color(R.color.mc_muted));
        tv.setPadding(0, dp(8), 0, dp(8));
        return tv;
    }

    // ================= 일별 =================

    private void drawWeekStrip() {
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
            if (isSelected || dateKey(day).equals(today)) num.setTypeface(null, Typeface.BOLD);

            cell.addView(name);
            cell.addView(num);
            long millis = day.getTimeInMillis();
            cell.setOnClickListener(v -> {
                selected.setTimeInMillis(millis);
                drawWeekStrip();
                loadDay();
            });
            b.weekStrip.addView(cell);
            day.add(Calendar.DATE, 1);
        }
    }

    private void loadDay() {
        String date = dateKey(selected);
        b.tvSelectedDate.setText(new SimpleDateFormat("M월 d일 EEEE", Locale.KOREA).format(selected.getTime()));

        Tasks.whenAllSuccess(
                        new MealRecordRepository(patientUid).getRecords(date),
                        new MedicationRecordRepository(patientUid).getRecords(date))
                .addOnSuccessListener(results -> {
                    if (weekly || !date.equals(dateKey(selected))) return;   // 그사이 다른 날짜를 눌렀으면 무시
                    rows.clear();
                    for (MealRecord r : (List<MealRecord>) results.get(0)) addMealRow(r);
                    for (MedicationRecord r : (List<MedicationRecord>) results.get(1)) addMedRow(r);
                    Collections.sort(rows, (x, y) -> x[0].compareTo(y[0]));
                    showRows();
                })
                .addOnFailureListener(e -> {
                    Log.e("Record", "기록 불러오기 실패", e);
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
        String name = MedicationAlarmReceiver.shortName(drug != null ? drug.toString() : null) + " 복약";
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

    // ================= 날짜 도우미 =================

    static Calendar mondayOf(Calendar c) {
        Calendar m = (Calendar) c.clone();
        int offset = (m.get(Calendar.DAY_OF_WEEK) + 5) % 7;   // 월요일 0 ~ 일요일 6
        m.add(Calendar.DATE, -offset);
        return m;
    }

    static String dateKey(Calendar c) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(c.getTime());
    }

    private int dayIndex(String date, Calendar monday) {
        Calendar d = (Calendar) monday.clone();
        for (int i = 0; i < 7; i++) {
            if (dateKey(d).equals(date)) return i;
            d.add(Calendar.DATE, 1);
        }
        return -1;
    }

    static String mealName(String type) {
        if ("breakfast".equals(type)) return "아침";
        if ("lunch".equals(type)) return "점심";
        if ("dinner".equals(type)) return "저녁";
        return "";
    }

    private int toMinutes(String hhmm) {
        String[] p = hhmm.split(":");
        return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
    }

    private String toTime(Timestamp t) {
        return t != null ? new SimpleDateFormat("HH:mm", Locale.KOREA).format(t.toDate()) : "--:--";
    }

    private int color(int res) {
        return ContextCompat.getColor(this, res);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
