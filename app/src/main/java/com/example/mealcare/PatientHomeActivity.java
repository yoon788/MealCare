package com.example.mealcare;

import android.Manifest;
import android.content.Intent;
import android.provider.Settings;
import android.os.Build;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.example.mealcare.community.CommunityMainActivity;
import com.example.mealcare.data.CareLinkRepository;
import com.example.mealcare.data.MealPlanRepository;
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentChange;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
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
        findViewById(R.id.btnAlarmSettings).setOnClickListener(v -> showAlarmSettings());
        findViewById(R.id.tvGuardianLine).setOnClickListener(v ->
                startActivity(new Intent(this, InviteCodeActivity.class)));

        // 하단 커뮤니티 탭에서 게시글 목록을 엽니다. 뒤로 가면 이 환자 홈으로 돌아옵니다.
        findViewById(R.id.navCommunity).setOnClickListener(v ->
                CommunityMainActivity.openFromHome(this, uid));

        // 복약 관리 화면 연결
        findViewById(R.id.btnGoMedication).setOnClickListener(v -> openMedication(null));
        findViewById(R.id.navMedication).setOnClickListener(v -> openMedication(null));
        findViewById(R.id.navRecord).setOnClickListener(v ->
                startActivity(new Intent(this, DailyRecordActivity.class)));
        findViewById(R.id.btnGoRecord).setOnClickListener(v ->
                startActivity(new Intent(this, DailyRecordActivity.class)));
        findViewById(R.id.btnMealDone).setOnClickListener(v -> openMedication("done"));
        findViewById(R.id.btnMealSkip).setOnClickListener(v -> openMedication("skip"));

        users.getNickname(uid).addOnSuccessListener(name ->
                tvWelcome.setText(name + " 환자님"));

        listenNudges();
    }

    // 보호자가 보낸 복약 알림 요청을 받아 휴대폰 알림으로 띄우고, 띄운 요청은 지움
    // 홈 화면이 살아 있는 동안 계속 들음 (다른 화면에 있거나 앱을 내려놔도 받음)
    private ListenerRegistration nudgeListener;

    private void listenNudges() {
        if (nudgeListener != null) return;
        nudgeListener = FirebaseFirestore.getInstance().collection("patients").document(uid).collection("nudges")
                .addSnapshotListener((snap, e) -> {
                    if (e != null) {
                        Log.e("PatientHome", "보호자 알림 받기 실패 (보안 규칙 배포 확인)", e);
                        return;
                    }
                    if (snap == null) return;
                    for (DocumentChange change : snap.getDocumentChanges()) {
                        if (change.getType() != DocumentChange.Type.ADDED) continue;
                        DocumentSnapshot doc = change.getDocument();
                        MedicationAlarmReceiver.show(this, doc.getId().hashCode(),
                                "👪 " + doc.getString("fromName") + "님이 복약을 확인해 달래요",
                                doc.getString("message"));
                        doc.getReference().delete();
                    }
                });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (nudgeListener != null) nudgeListener.remove();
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
                    View card = findViewById(R.id.guardianCard);
                    TextView line = findViewById(R.id.tvGuardianLine);
                    if (links.isEmpty()) {
                        tvGuardians.setText("아직 연결된 보호자가 없습니다.");
                        card.setVisibility(View.VISIBLE);
                        line.setVisibility(View.GONE);
                        return;
                    }
                    card.setVisibility(View.GONE);
                    line.setVisibility(View.VISIBLE);
                    List<Task<String>> tasks = new ArrayList<>();
                    for (CareLink link : links) {
                        tasks.add(users.getNickname(link.getCaregiverUid()));
                    }
                    Tasks.<String>whenAllSuccess(tasks).addOnSuccessListener(names -> {
                        tvGuardians.setText(String.join(", ", names) + " · 기록을 공유하고 있습니다.");
                        line.setText("👤 " + String.join(", ", names) + " 님과 기록 공유 중  ›");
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

        // 식사 예정: 아침·점심·저녁 칸 (누르면 시간 변경, 기록하면 실제 시각 표시)
        homeMealList.removeAllViews();
        List<String> mealIds = new ArrayList<>(mealTimes.keySet());
        Collections.sort(mealIds, (x, y) -> mealTimes.get(x).compareTo(mealTimes.get(y)));
        for (String id : mealIds) {
            String status = actualTimes.containsKey(id) ? "✓ " + actualTimes.get(id)
                    : skipped.containsKey(id) ? "결식" : "예정";
            addMealCell(id, mealNames.get(id), mealTimes.get(id), status);

            // 아직 기록 안 한 식사는 예정 시각에 "OO 드실 시간이에요" 알림
            if ("예정".equals(status) && toMinutes(mealTimes.get(id)) > nowMinutes()) {
                MedicationAlarmReceiver.scheduleMeal(this, id, mealNames.get(id), mealTimes.get(id));
            } else {
                MedicationAlarmReceiver.cancelMeal(this, id);
            }
        }
        if (mealIds.isEmpty()) addEmpty(homeMealList, "약을 등록하면 식사 일정이 만들어져요.");

        // 오늘 복약 (식후 약은 실제 식사 시각 + N분으로 Auto Shift)
        Map<String, MedicationRecord> taken = new HashMap<>();
        for (MedicationRecord r : doseRecords) {
            if ("taken".equals(r.getStatus())) taken.put(r.getPlanId() + "|" + r.getSlotId(), r);
        }
        List<Dose> doses = new ArrayList<>();
        int dow = todayDayOfWeek();
        for (MedicationPlans p : planSnap.toObjects(MedicationPlans.class)) {
            if (p.getDoseSlots() == null) continue;
            String name = p.getDrugName() != null ? p.getDrugName() : "이름 없는 약";
            for (DoseSlot s : p.getDoseSlots()) {
                if (s.getDaysOfWeek() != null && !s.getDaysOfWeek().contains(dow)) continue;
                int offset = s.getOffsetMinutes() != null ? s.getOffsetMinutes() : 0;
                Dose d = new Dose();
                d.planId = p.getPlanId();
                d.slotId = s.getSlotId();
                d.name = name;

                if ("fixed".equals(s.getTimingType())) {
                    d.time = s.getLocalTime();
                    if (d.time == null) continue;
                    d.tag = "시간 고정";
                    d.group = groupByTime(d.time, mealIds);
                } else {
                    String mealId = s.getMealPlanId();
                    if (mealTimes.get(mealId) == null) continue;
                    String planned = toTime(toMinutes(mealTimes.get(mealId)) + offset);
                    d.tag = (offset < 0 ? "식전 " : "식후 ") + Math.abs(offset) + "분";
                    d.group = mealId;
                    d.time = planned;
                    if (offset >= 0 && actualTimes.containsKey(mealId)) {
                        d.time = toTime(toMinutes(actualTimes.get(mealId)) + offset);
                        if (!d.time.equals(planned)) {
                            d.shiftFrom = planned;
                            d.shiftBase = mealNames.get(mealId) + " " + actualTimes.get(mealId);
                        }
                    } else if (skipped.containsKey(mealId)) {
                        d.tag += " · 결식";
                        d.skippedMeal = offset >= 0;   // 결식한 끼니의 식후 약은 알림 안 함
                    }
                }
                MedicationRecord rec = taken.get(d.planId + "|" + d.slotId);
                d.status = rec != null ? "완료"
                        : toMinutes(d.time) <= nowMinutes() ? "미확인" : "예정";
                if (rec != null && rec.getCreatedByUid() != null && !rec.getCreatedByUid().equals(uid)) {
                    d.tag += " · 보호자 기록";   // 보호자가 대신 기록한 복용 (윤지원)
                }
                doses.add(d);

                // 홈만 열어도 오늘 남은 약 알림이 예약되도록 (복약 관리 화면과 같은 기준)
                if ("예정".equals(d.status) && !d.skippedMeal && MedicationAlarmReceiver.isOn(p)) {
                    MedicationAlarmReceiver.schedule(this, d.planId, d.slotId, name,
                            d.tag + " · " + d.time, d.time);
                } else {
                    MedicationAlarmReceiver.cancel(this, d.planId, d.slotId);
                }
            }
        }
        Collections.sort(doses, (x, y) -> x.time.compareTo(y.time));

        showNextDose(doses);
        // 묶음 안에 넣을 식사 구분선 문구: 실제 식사 시각, 결식, 예정 시각
        Map<String, String> mealLines = new HashMap<>();
        for (String id : mealIds) {
            String name = mealNames.get(id) + " 식사";
            if (actualTimes.containsKey(id)) mealLines.put(id, actualTimes.get(id) + "|" + name + " " + actualTimes.get(id));
            else if (skipped.containsKey(id)) mealLines.put(id, mealTimes.get(id) + "|" + name + " · 결식");
            else mealLines.put(id, mealTimes.get(id) + "|" + name + " " + mealTimes.get(id) + " 예정");
        }
        showGroups(doses, mealIds, mealNames, mealLines);
    }

    // 오늘 복약 한 건
    private static class Dose {
        String planId, slotId, name, time, tag, status, group;
        String shiftFrom, shiftBase;   // Auto Shift로 옮겨졌으면 원래 시각과 기준 식사
        boolean skippedMeal;           // 결식한 끼니의 식후 약
    }

    // 식사 무관 약은 시각이 가까운 끼니 묶음에 넣음 (11시 전 아침, 16시 전 점심, 그 뒤 저녁)
    private String groupByTime(String time, List<String> mealIds) {
        int m = toMinutes(time);
        String id = m < 11 * 60 ? "breakfast" : m < 16 * 60 ? "lunch" : "dinner";
        return mealIds.contains(id) ? id : "etc";
    }

    // ---------- 다음 복약 카드 ----------

    private void showNextDose(List<Dose> doses) {
        View card = findViewById(R.id.nextDoseCard);
        if (doses.isEmpty()) {
            card.setVisibility(View.GONE);
            return;
        }
        card.setVisibility(View.VISIBLE);
        TextView label = findViewById(R.id.tvNextLabel);
        TextView left = findViewById(R.id.tvNextLeft);
        TextView time = findViewById(R.id.tvNextTime);
        TextView tag = findViewById(R.id.tvNextTag);
        TextView name = findViewById(R.id.tvNextName);
        TextView shift = findViewById(R.id.tvNextShift);
        TextView take = findViewById(R.id.btnNextTake);

        Dose next = null;
        for (Dose d : doses) {
            if ("예정".equals(d.status)) {
                next = d;
                break;
            }
        }
        if (next == null) {
            label.setText("🎉 오늘 복약 끝");
            left.setText("");
            time.setText("완료");
            tag.setText("");
            name.setText("오늘 먹을 약을 모두 챙겼어요");
            shift.setVisibility(View.GONE);
            take.setVisibility(View.GONE);
            return;
        }

        int min = toMinutes(next.time) - nowMinutes();
        label.setText("💊 다음 복약");
        left.setText(min >= 60 ? min / 60 + "시간 " + min % 60 + "분 후" : min + "분 후");
        time.setText(next.time);
        tag.setText(next.tag);
        name.setText(shortName(next.name));
        if (next.shiftFrom != null) {
            shift.setText("🍽 " + next.shiftBase + " 식사 기준 · 원래 " + next.shiftFrom);
            shift.setVisibility(View.VISIBLE);
        } else {
            shift.setVisibility(View.GONE);
        }
        Dose target = next;
        take.setVisibility(View.VISIBLE);
        take.setOnClickListener(v -> takeDose(target));
    }

    private String shortName(String name) {
        return MedicationAlarmReceiver.shortName(name);
    }

    // 복약 관리 화면과 같은 방식으로 복용 완료 저장 (실제 복용 시각 포함)
    private void takeDose(Dose d) {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
        MedicationRecordRepository repo = new MedicationRecordRepository(uid);
        repo.saveRecord(d.planId, d.slotId, today, true)
                .onSuccessTask(id -> repo.getRecords(today))
                .onSuccessTask(list -> {
                    for (MedicationRecord r : list) {
                        if (d.planId.equals(r.getPlanId()) && d.slotId.equals(r.getSlotId())) {
                            return repo.correctRecord(r, true, Timestamp.now(), r.getNote());
                        }
                    }
                    return Tasks.forException(new IllegalStateException("저장한 복약 기록을 찾을 수 없습니다."));
                })
                .addOnSuccessListener(rev -> {
                    Toast.makeText(this, shortName(d.name) + " 복용 완료", Toast.LENGTH_SHORT).show();
                    loadToday();
                })
                .addOnFailureListener(e -> {
                    Log.e("PatientHome", "복용 완료 저장 실패", e);
                    Toast.makeText(this, "저장 실패: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
    }

    // ---------- 식사 예정 칸 ----------

    private void addMealCell(String mealPlanId, String mealName, String planned, String status) {
        boolean done = status.startsWith("✓");
        boolean skip = "결식".equals(status);

        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(8, 20, 8, 20);
        cell.setBackgroundResource(done ? R.drawable.mc_card_mint : R.drawable.mc_card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp.setMarginEnd(homeMealList.getChildCount() < 2 ? dp(6) : 0);
        cell.setLayoutParams(lp);

        cell.addView(text(mealIcon(mealPlanId) + " " + mealName, 11, R.color.mc_muted, false));
        cell.addView(text(planned, 16, R.color.mc_text, true));
        cell.addView(text(status, 10, done ? R.color.mc_primary : skip ? R.color.mc_amber : R.color.mc_muted, done || skip));

        cell.setOnClickListener(v -> askMealTime(mealPlanId, mealName, planned));
        homeMealList.addView(cell);
    }

    // ---------- 오늘 일정: 아침·점심·저녁 묶음 ----------

    private void showGroups(List<Dose> doses, List<String> mealIds, Map<String, String> mealNames,
                            Map<String, String> mealLines) {
        homeMedList.removeAllViews();
        int done = 0, missed = 0, pending = 0;
        for (Dose d : doses) {
            if ("완료".equals(d.status)) done++;
            else if ("미확인".equals(d.status)) missed++;
            else pending++;
        }
        ((TextView) findViewById(R.id.tvTodaySummary)).setText(
                doses.isEmpty() ? "" : "완료 " + done + " · 미확인 " + missed + " · 예정 " + pending);

        List<String> order = new ArrayList<>(mealIds);
        order.add("etc");
        for (String group : order) {
            View box = getLayoutInflater().inflate(R.layout.item_home_group, homeMedList, false);
            LinearLayout items = box.findViewById(R.id.groupItems);
            // 식사 구분선은 시각 순서에 맞는 자리에 한 번 넣음 (식전 약 → ─ 아침 식사 ─ → 식후 약)
            String line = mealLines.get(group);
            boolean lineAdded = line == null;
            int count = 0;
            for (Dose d : doses) {
                if (!group.equals(d.group)) continue;
                if (!lineAdded && d.time.compareTo(line.split("\\|")[0]) > 0) {
                    items.addView(mealDivider(line.split("\\|")[1]));
                    lineAdded = true;
                }
                items.addView(doseRow(d, items));
                count++;
            }
            if (count == 0) continue;
            if (!lineAdded) items.addView(mealDivider(line.split("\\|")[1]));

            String title = "etc".equals(group) ? "기타" : mealNames.get(group);
            ((TextView) box.findViewById(R.id.tvGroupTitle)).setText(mealIcon(group) + "  " + title);
            box.findViewById(R.id.groupBar).setBackgroundColor(Color.parseColor(groupColor(group)));
            homeMedList.addView(box);
        }
        if (doses.isEmpty()) addEmpty(homeMedList, "오늘 먹을 약이 없어요. 복약 관리에서 약을 등록하세요.");
    }

    // ───── 아침 식사 08:20 ───── (연한 구분선)
    private View mealDivider(String label) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView tv = text(label, 10, R.color.mc_muted, false);
        tv.setPadding(dp(8), 0, dp(8), 0);
        row.addView(dividerLine());
        row.addView(tv);
        row.addView(dividerLine());
        return row;
    }

    private View dividerLine() {
        View line = new View(this);
        line.setBackgroundColor(ContextCompat.getColor(this, R.color.mc_line));
        line.setLayoutParams(new LinearLayout.LayoutParams(0, dp(1), 1));
        return line;
    }

    private View doseRow(Dose d, LinearLayout parent) {
        View row = getLayoutInflater().inflate(R.layout.item_home_dose, parent, false);
        ((TextView) row.findViewById(R.id.tvDoseTime)).setText(d.time);
        ((TextView) row.findViewById(R.id.tvDoseName)).setText(shortName(d.name));
        ((TextView) row.findViewById(R.id.tvDoseTag)).setText(d.tag);
        if (d.shiftFrom != null) {
            TextView shift = row.findViewById(R.id.tvDoseShift);
            shift.setText("⚡ 식사에 맞춰 조정 · 원래 " + d.shiftFrom);
            shift.setVisibility(View.VISIBLE);
        }
        TextView chip = row.findViewById(R.id.tvDoseStatus);
        chip.setText(d.status);
        int style = "완료".equals(d.status) ? MINT : "미확인".equals(d.status) ? AMBER : GRAY;
        chip.setBackgroundResource(style == MINT ? R.drawable.mc_chip_mint : style == AMBER ? R.drawable.mc_chip_amber : R.drawable.mc_chip_gray);
        chip.setTextColor(ContextCompat.getColor(this, style == MINT ? R.color.mc_primary : style == AMBER ? R.color.mc_amber : R.color.mc_muted));
        row.setOnClickListener(v -> openMedication(null));
        return row;
    }

    private String mealIcon(String mealPlanId) {
        if ("breakfast".equals(mealPlanId)) return "☀";
        if ("lunch".equals(mealPlanId)) return "🌤";
        if ("dinner".equals(mealPlanId)) return "🌙";
        return "💊";
    }

    private String groupColor(String mealPlanId) {
        if ("breakfast".equals(mealPlanId)) return "#E3B65A";
        if ("lunch".equals(mealPlanId)) return "#5BA889";
        if ("dinner".equals(mealPlanId)) return "#7C95C9";
        return "#B3B3B3";
    }

    private TextView text(String value, int sp, int colorRes, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextSize(sp);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(ContextCompat.getColor(this, colorRes));
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---------- 알림 설정 ----------

    private void showAlarmSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);

        MaterialSwitch meal = settingRow(box, "🍽 식사 알림", "식사 예정 시각에 '드실 시간이에요' 알림",
                MedicationAlarmReceiver.isMealAlarmOn(this));
        MaterialSwitch med = settingRow(box, "💊 복약 알림", "복용 시각에 알림 (약별 설정은 약 등록·수정에서)",
                MedicationAlarmReceiver.isMedAlarmOn(this));

        // 휴대폰 알림 권한 상태: 꺼져 있으면 알림이 오지 않음
        boolean allowed = NotificationManagerCompat.from(this).areNotificationsEnabled();
        TextView permission = text(allowed ? "휴대폰 알림 권한: 허용됨 ✓" : "휴대폰 알림 권한이 꺼져 있어 알림이 오지 않아요",
                11, allowed ? R.color.mc_primary : R.color.mc_amber, true);
        permission.setGravity(Gravity.START);
        permission.setPadding(0, dp(14), 0, dp(4));
        box.addView(permission);

        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("알림 설정")
                .setView(box)
                .setPositiveButton("저장", (d, w) -> {
                    MedicationAlarmReceiver.setMealAlarmOn(this, meal.isChecked());
                    MedicationAlarmReceiver.setMedAlarmOn(this, med.isChecked());
                    Toast.makeText(this, "알림 설정을 저장했어요", Toast.LENGTH_SHORT).show();
                    loadToday();   // 바뀐 설정으로 오늘 알림 다시 예약·취소
                })
                .setNegativeButton("취소", null);
        if (!allowed) dialog.setNeutralButton("권한 설정", (d, w) -> openNotificationSettings());
        dialog.show();
    }

    private MaterialSwitch settingRow(LinearLayout box, String title, String sub, boolean on) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView t = text(title, 14, R.color.mc_text, true);
        TextView s = text(sub, 11, R.color.mc_muted, false);
        t.setGravity(Gravity.START);
        s.setGravity(Gravity.START);
        texts.addView(t);
        texts.addView(s);

        MaterialSwitch sw = new MaterialSwitch(this);
        sw.setChecked(on);
        row.addView(texts);
        row.addView(sw);
        box.addView(row);
        return sw;
    }

    // 휴대폰 설정의 이 앱 알림 화면 열기 (Android 13 이상은 권한 요청 창)
    private void openNotificationSettings() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;
        }
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        startActivity(intent);
    }

    // ---------- 식사 시간 변경 ----------

    private void askMealTime(String mealPlanId, String mealName, String current) {
        TimeWheel.show(this, mealName + " 식사 시간 변경", current,
                time -> saveMealTime(mealPlanId, mealName, time));
    }

    // 팀 DB 코드(MealPlanRepository)로 모든 요일의 식사 시각을 바꿔 저장
    // 식사에 연결된 약의 복용 시각과 알림은 홈을 다시 불러오면서 새 시각 기준으로 바뀜
    private void saveMealTime(String mealPlanId, String mealName, String time) {
        MealPlanRepository meals = new MealPlanRepository(uid);
        meals.getPlan(mealPlanId)
                .onSuccessTask(plan -> {
                    for (MealScheduleEntry e : plan.getWeeklySchedule()) e.setLocalTime(time);
                    // 예전에 만든 식사 계획은 알림 설정이 "enabled" 키라서 팀 모델 형식으로 바꿔 저장
                    Map<String, Object> r = plan.getReminderSettings();
                    if (r == null || !(r.get("alarmEnabled") instanceof Boolean)) plan.configureReminder(true, 0);
                    return meals.updatePlan(plan);
                })
                .addOnSuccessListener(v -> {
                    Toast.makeText(this, mealName + " 식사 시간을 " + time + "(으)로 바꿨어요", Toast.LENGTH_SHORT).show();
                    loadToday();
                })
                .addOnFailureListener(e -> {
                    Log.e("PatientHome", "식사 시간 변경 실패", e);
                    Toast.makeText(this, "식사 시간 변경 실패: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
    }

    private static final int MINT = 0, AMBER = 1, GRAY = 2;

    private View addRow(LinearLayout list, int icon, String title, String sub, String status, int style) {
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
        return row;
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
