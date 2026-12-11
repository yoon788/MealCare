package com.example.mealcare;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.mealcare.community.CommunityMainActivity;
import com.example.mealcare.data.CareLinkRepository;
import com.example.mealcare.data.MealRecordRepository;
import com.example.mealcare.data.MedicationRecordRepository;
import com.example.mealcare.data.UserRepository;
import com.example.mealcare.data.model.CareLink;
import com.example.mealcare.data.model.DoseSlot;
import com.example.mealcare.data.model.MealPlan;
import com.example.mealcare.data.model.MealRecord;
import com.example.mealcare.data.model.MealScheduleEntry;
import com.example.mealcare.data.model.MedicationPlans;
import com.example.mealcare.data.model.MedicationRecord;
import com.google.android.gms.tasks.Task;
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
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class PatientHomeActivity extends AppCompatActivity {

    private final UserRepository users = new UserRepository();
    private final CareLinkRepository careLinks = new CareLinkRepository();
    private TextView tvWelcome, tvGuardians;
    private LinearLayout homeMealList, homeMedList;
    private String uid;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_patient_home);

        uid = FirebaseAuth.getInstance().getCurrentUser().getUid();
        tvWelcome = findViewById(R.id.tvWelcome);
        tvGuardians = findViewById(R.id.tvGuardians);
        homeMealList = findViewById(R.id.homeMealList);
        homeMedList = findViewById(R.id.homeMedList);

        TextView tvDate = findViewById(R.id.tvDate);
        tvDate.setText(new SimpleDateFormat("yyyy년 M월 d일 EEEE", Locale.KOREA).format(new Date()));

        findViewById(R.id.btnInvite).setOnClickListener(v ->
                startActivity(new Intent(this, InviteCodeActivity.class)));
        findViewById(R.id.btnLogout).setOnClickListener(v -> AuthRouter.logout(this));

        // 하단 커뮤니티 탭에서 게시글 목록을 엽니다. 뒤로 가면 이 환자 홈으로 돌아옵니다.
        findViewById(R.id.navCommunity).setOnClickListener(v ->
                CommunityMainActivity.openFromHome(this, uid));

        // 복약 관리 화면 연결
        findViewById(R.id.btnGoMedication).setOnClickListener(v -> openMedication(null));
        findViewById(R.id.navMedication).setOnClickListener(v -> openMedication(null));
        findViewById(R.id.btnMealDone).setOnClickListener(v -> openMedication("done"));
        findViewById(R.id.btnMealSkip).setOnClickListener(v -> openMedication("skip"));

        users.getNickname(uid).addOnSuccessListener(name ->
                tvWelcome.setText(name + " 환자님"));
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadGuardians(); // 초대 화면에서 돌아올 때마다 새로고침
        loadToday();     // 복약 관리 화면에서 돌아오면 식사·복약 일정도 새로고침
    }

    private void loadGuardians() {
        careLinks.getMyCareLinks()
                .addOnSuccessListener(links -> {
                    if (links.isEmpty()) {
                        tvGuardians.setText("아직 연결된 보호자가 없습니다.");
                        return;
                    }
                    List<Task<String>> tasks = new ArrayList<>();
                    for (CareLink link : links) {
                        tasks.add(users.getNickname(link.getCaregiverUid()));
                    }
                    Tasks.<String>whenAllSuccess(tasks).addOnSuccessListener(names -> {
                        tvGuardians.setText(String.join(", ", names) + " · 기록을 공유하고 있습니다.");
                    });
                });
    }

    // mealAction: "done"(식사 완료), "skip"(결식), null(그냥 이동)
    private void openMedication(String mealAction) {
        Intent intent = new Intent(this, MedicationManagementActivity.class);
        if (mealAction != null) intent.putExtra("mealAction", mealAction);
        startActivity(intent);
    }

    // ---------- 오늘의 식사 일정 · 오늘의 복약 일정 (실제 기록) ----------

    private void loadToday() {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
        DocumentReference patient = FirebaseFirestore.getInstance().collection("patients").document(uid);

        // 식사 계획, 복약 계획, 오늘 식사 기록, 오늘 복약 기록을 한 번에 불러온다
        Tasks.whenAllSuccess(
                        patient.collection("mealPlans").get(),
                        patient.collection("medicationPlans").whereEqualTo("status", "active").get(),
                        new MealRecordRepository(uid).getRecords(today),
                        new MedicationRecordRepository(uid).getRecords(today))
                .addOnSuccessListener(results -> showToday(
                        (QuerySnapshot) results.get(0),
                        (QuerySnapshot) results.get(1),
                        (List<MealRecord>) results.get(2),
                        (List<MedicationRecord>) results.get(3)))
                .addOnFailureListener(e -> Log.e("PatientHome", "오늘 일정 불러오기 실패", e));
    }

    private void showToday(QuerySnapshot mealSnap, QuerySnapshot planSnap,
                           List<MealRecord> mealRecords, List<MedicationRecord> doseRecords) {
        Map<String, String> mealTimes = new HashMap<>();   // mealPlanId → 예정 시각
        Map<String, String> mealNames = new HashMap<>();
        Map<String, String> actualTimes = new HashMap<>(); // mealPlanId → 실제 식사 시각
        Map<String, String> skipped = new HashMap<>();
        for (MealPlan m : mealSnap.toObjects(MealPlan.class)) {
            if (!"active".equals(m.getStatus())) continue;
            String time = timeForToday(m.getWeeklySchedule());
            if (time == null) continue;
            mealTimes.put(m.getMealPlanId(), time);
            mealNames.put(m.getMealPlanId(), m.getMealName());
        }
        for (MealRecord r : mealRecords) {
            if ("completed".equals(r.getStatus()) && r.getCompletedAt() != null) {
                actualTimes.put(r.getMealPlanId(), toTime(r.getCompletedAt()));
            } else if ("skipped".equals(r.getStatus())) {
                skipped.put(r.getMealPlanId(), "결식");
            }
        }

        // 식사 일정
        homeMealList.removeAllViews();
        List<String> mealIds = new ArrayList<>(mealTimes.keySet());
        Collections.sort(mealIds, (x, y) -> mealTimes.get(x).compareTo(mealTimes.get(y)));
        for (String id : mealIds) {
            String planned = mealTimes.get(id);
            if (actualTimes.containsKey(id)) {
                addRow(homeMealList, R.drawable.mc_ic_clock, mealNames.get(id),
                        "예정 " + planned + " · 실제 " + actualTimes.get(id), "완료", MINT);
            } else if (skipped.containsKey(id)) {
                addRow(homeMealList, R.drawable.mc_ic_clock, mealNames.get(id), planned + " · 식사를 걸렀어요", "결식", AMBER);
            } else {
                addRow(homeMealList, R.drawable.mc_ic_clock, mealNames.get(id), planned + " 예정", "예정", GRAY);
            }
        }
        if (mealIds.isEmpty()) addEmpty(homeMealList, "약을 등록하면 식사 일정이 만들어져요.");

        // 복약 일정 (식후 약은 실제 식사 시각 + N분으로 Auto Shift)
        Map<String, MedicationRecord> taken = new HashMap<>();
        for (MedicationRecord r : doseRecords) {
            if ("taken".equals(r.getStatus())) taken.put(r.getPlanId() + "|" + r.getSlotId(), r);
        }
        List<String[]> rows = new ArrayList<>();   // {시각, 약 이름, 설명, 상태}
        int dow = todayDayOfWeek();
        for (MedicationPlans p : planSnap.toObjects(MedicationPlans.class)) {
            if (p.getDoseSlots() == null) continue;
            String name = p.getDrugName() != null ? p.getDrugName() : "이름 없는 약";
            for (DoseSlot s : p.getDoseSlots()) {
                if (s.getDaysOfWeek() != null && !s.getDaysOfWeek().contains(dow)) continue;
                int offset = s.getOffsetMinutes() != null ? s.getOffsetMinutes() : 0;
                String mealId = s.getMealPlanId();
                String time, desc;

                if ("fixed".equals(s.getTimingType())) {
                    time = s.getLocalTime();
                    desc = "식사 무관 · " + time;
                } else {
                    if (mealTimes.get(mealId) == null) continue;
                    String planned = toTime(toMinutes(mealTimes.get(mealId)) + offset);
                    String when = mealNames.get(mealId) + (offset < 0 ? " 식전 " : " 식후 ") + Math.abs(offset) + "분";
                    if (offset >= 0 && actualTimes.containsKey(mealId)) {
                        time = toTime(toMinutes(actualTimes.get(mealId)) + offset);
                        desc = when + " · " + time + (time.equals(planned) ? "" : " (Auto Shift, 원래 " + planned + ")");
                    } else {
                        time = planned;
                        desc = when + " · " + time + (skipped.containsKey(mealId) ? " · 결식" : "");
                    }
                }
                if (time == null) continue;

                MedicationRecord rec = taken.get(p.getPlanId() + "|" + s.getSlotId());
                String status = rec != null ? "완료"
                        : toMinutes(time) <= nowMinutes() ? "미확인" : "예정";
                if (rec != null && rec.getCreatedByUid() != null && !rec.getCreatedByUid().equals(uid)) {
                    desc += " · 보호자 기록";
                }
                rows.add(new String[]{time, name, desc, status});
            }
        }
        Collections.sort(rows, (x, y) -> x[0].compareTo(y[0]));

        homeMedList.removeAllViews();
        for (String[] r : rows) {
            int style = "완료".equals(r[3]) ? MINT : "미확인".equals(r[3]) ? AMBER : GRAY;
            addRow(homeMedList, R.drawable.mc_ic_pill, r[1], r[2], r[3], style);
        }
        if (rows.isEmpty()) addEmpty(homeMedList, "오늘 먹을 약이 없어요. 복약 관리에서 약을 등록하세요.");
    }

    private static final int MINT = 0, AMBER = 1, GRAY = 2;

    private void addRow(LinearLayout list, int icon, String title, String sub, String status, int style) {
        View row = getLayoutInflater().inflate(R.layout.item_home_schedule, list, false);
        ((ImageView) row.findViewById(R.id.ivIcon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.tvTitle)).setText(title);
        ((TextView) row.findViewById(R.id.tvSub)).setText(sub);

        TextView chip = row.findViewById(R.id.tvStatus);
        chip.setText(status);
        int bg = style == MINT ? R.drawable.mc_chip_mint : style == AMBER ? R.drawable.mc_chip_amber : R.drawable.mc_chip_gray;
        int color = style == MINT ? R.color.mc_primary : style == AMBER ? R.color.mc_amber : R.color.mc_muted;
        chip.setBackgroundResource(bg);
        chip.setTextColor(ContextCompat.getColor(this, color));

        row.setOnClickListener(v -> openMedication(null));
        list.addView(row);
    }

    private void addEmpty(LinearLayout list, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(ContextCompat.getColor(this, R.color.mc_muted));
        tv.setPadding(8, 8, 8, 24);
        list.addView(tv);
    }

    private int todayDayOfWeek() {
        int dow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK);  // 일요일 1 ~ 토요일 7
        return (dow + 5) % 7 + 1;                                     // 월요일 1 ~ 일요일 7
    }

    private String timeForToday(List<MealScheduleEntry> schedule) {
        if (schedule == null) return null;
        for (MealScheduleEntry e : schedule) {
            if (e.getDaysOfWeek() != null && e.getDaysOfWeek().contains(todayDayOfWeek())) return e.getLocalTime();
        }
        return null;
    }

    private String toTime(Timestamp t) {
        return new SimpleDateFormat("HH:mm", Locale.KOREA).format(t.toDate());
    }

    private String toTime(int minutes) {
        int m = ((minutes % 1440) + 1440) % 1440;
        return String.format(Locale.KOREA, "%02d:%02d", m / 60, m % 60);
    }

    private int toMinutes(String hhmm) {
        String[] p = hhmm.split(":");
        return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
    }

    private int nowMinutes() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
    }
}
