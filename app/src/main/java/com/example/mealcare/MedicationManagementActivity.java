package com.example.mealcare;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.mealcare.data.MealRecordRepository;
import com.example.mealcare.data.MedicationPlanRepository;
import com.example.mealcare.data.MedicationRecordRepository;
import com.example.mealcare.data.model.DoseSlot;
import com.example.mealcare.data.model.MealPlan;
import com.example.mealcare.data.model.MealRecord;
import com.example.mealcare.data.model.MealScheduleEntry;
import com.example.mealcare.data.model.MedicationPlans;
import com.example.mealcare.data.model.MedicationRecord;
import com.example.mealcare.databinding.ItemMedicationBinding;
import com.example.mealcare.databinding.Screen08MedicationManagementBinding;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MedicationManagementActivity extends AppCompatActivity {

    // 오늘 먹을 약 한 회차
    private static class DoseItem {
        MedicationPlans plan;
        DoseSlot slot;
        String drugName;
        String plannedTime;       // 식사 예정 시각 기준 시각 "HH:mm"
        String time;              // 실제로 보여줄 시각 (Auto Shift 적용 후)
        MedicationRecord record;  // 아직 기록이 없으면 null
    }

    private Screen08MedicationManagementBinding b;
    private FirebaseFirestore db;
    private MealRecordRepository mealRecords;
    private MedicationRecordRepository doseRecords;
    private String today;

    private final Map<String, String> mealTimes = new HashMap<>();        // mealPlanId → 오늘 예정 시각
    private final Map<String, String> mealNames = new HashMap<>();        // mealPlanId → "아침" 등
    private final Map<String, String> actualMealTimes = new HashMap<>();  // mealPlanId → 실제 식사 완료 시각
    private final Set<String> skippedMeals = new HashSet<>();             // 오늘 결식한 mealPlanId
    private final Map<String, MealRecord> mealRecordMap = new HashMap<>();
    private final List<MedicationPlans> plans = new ArrayList<>();
    private final Map<String, String> drugNames = new HashMap<>();
    private final List<DoseItem> items = new ArrayList<>();

    private String pendingMealAction;   // 홈에서 넘어온 "done"(식사 완료) / "skip"(결식)

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = Screen08MedicationManagementBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        db = FirebaseFirestore.getInstance();
        mealRecords = new MealRecordRepository(getUid());
        doseRecords = new MedicationRecordRepository(getUid());
        today = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
        pendingMealAction = getIntent().getStringExtra("mealAction");

        b.btnBack.setOnClickListener(v -> finish());
        b.btnAddMed.setOnClickListener(v ->
                startActivity(new Intent(this, MedicationSetupActivity.class)));
        b.btnTakeAll.setOnClickListener(v -> confirmTakeAll());

        // 아래 탭 (복약 관리는 지금 화면)
        b.navHome.setOnClickListener(v -> BottomNav.goHome(this, false));
        b.navCommunity.setOnClickListener(v -> BottomNav.goCommunity(this));
        b.navRecord.setOnClickListener(v -> BottomNav.goRecord(this, null));

        // Android 13 이상은 알림 권한을 직접 물어봐야 함
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadAll();
    }

    private String getUid() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        return user != null ? user.getUid() : "test-patient";
    }

    private CollectionReference patientCol(String name) {
        return db.collection("patients").document(getUid()).collection(name);
    }

    // ---------- 불러오기: 식사 계획 → 복약 계획 → 약 이름 → 식사 기록 → 복약 기록 ----------

    private void loadAll() {
        patientCol("mealPlans").get()
                .addOnSuccessListener(snap -> {
                    mealTimes.clear();
                    mealNames.clear();
                    for (MealPlan m : snap.toObjects(MealPlan.class)) {
                        if (!"active".equals(m.getStatus())) continue;
                        String time = timeForToday(m.getWeeklySchedule());
                        if (time != null) mealTimes.put(m.getMealPlanId(), time);
                        mealNames.put(m.getMealPlanId(), m.getMealName());
                    }
                    loadPlans();
                })
                .addOnFailureListener(this::showError);
    }

    private void loadPlans() {
        patientCol("medicationPlans").whereEqualTo("status", "active").get()
                .addOnSuccessListener(snap -> {
                    plans.clear();
                    plans.addAll(snap.toObjects(MedicationPlans.class));
                    loadDrugNames();
                })
                .addOnFailureListener(this::showError);
    }

    private void loadDrugNames() {
        List<Task<DocumentSnapshot>> tasks = new ArrayList<>();
        for (MedicationPlans p : plans) {
            if (p.getDrugId() != null) tasks.add(db.collection("drugs").document(p.getDrugId()).get());
        }
        Tasks.whenAllSuccess(tasks)
                .addOnSuccessListener(results -> {
                    drugNames.clear();
                    for (Object o : results) {
                        DocumentSnapshot doc = (DocumentSnapshot) o;
                        drugNames.put(doc.getId(), doc.getString("productName"));
                    }
                    loadMealRecords();
                })
                .addOnFailureListener(this::showError);
    }

    private void loadMealRecords() {
        mealRecords.getRecords(today)
                .addOnSuccessListener(list -> {
                    actualMealTimes.clear();
                    skippedMeals.clear();
                    mealRecordMap.clear();
                    for (MealRecord r : list) {
                        mealRecordMap.put(r.getMealPlanId(), r);
                        if ("completed".equals(r.getStatus()) && r.getCompletedAt() != null) {
                            actualMealTimes.put(r.getMealPlanId(), toTime(r.getCompletedAt()));
                        } else if ("skipped".equals(r.getStatus())) {
                            skippedMeals.add(r.getMealPlanId());
                        }
                    }
                    loadDoseRecords();
                })
                .addOnFailureListener(this::showError);
    }

    private void loadDoseRecords() {
        doseRecords.getRecords(today)
                .addOnSuccessListener(list -> {
                    Map<String, MedicationRecord> records = new HashMap<>();
                    for (MedicationRecord r : list) records.put(r.getPlanId() + "|" + r.getSlotId(), r);
                    buildItems(records);
                    showItems();
                    scheduleAlarms();

                    // 홈에서 식사 완료·결식을 누르고 들어온 경우 한 번만 처리
                    if (pendingMealAction != null) {
                        String action = pendingMealAction;
                        pendingMealAction = null;
                        askMeal(action);
                    }
                })
                .addOnFailureListener(this::showError);
    }

    // ---------- 오늘 복약 목록 만들기 ----------

    private void buildItems(Map<String, MedicationRecord> records) {
        items.clear();
        int dow = todayDayOfWeek();

        for (MedicationPlans p : plans) {
            if (p.getDoseSlots() == null) continue;
            for (DoseSlot s : p.getDoseSlots()) {
                if (s.getDaysOfWeek() != null && !s.getDaysOfWeek().contains(dow)) continue;

                String planned = plannedTime(s);
                if (planned == null) continue;

                DoseItem item = new DoseItem();
                item.plan = p;
                item.slot = s;
                item.drugName = p.getDrugName() != null ? p.getDrugName() : drugNames.get(p.getDrugId());
                item.plannedTime = planned;
                item.time = shiftedTime(s, planned);
                item.record = records.get(p.getPlanId() + "|" + s.getSlotId());
                items.add(item);
            }
        }
        Collections.sort(items, (x, y) -> x.time.compareTo(y.time));
    }

    // 원래 계획 시각: 고정 시각이면 그대로, 식사 연동이면 식사 예정 시각 + offsetMinutes
    private String plannedTime(DoseSlot s) {
        if ("fixed".equals(s.getTimingType())) return s.getLocalTime();
        String mealTime = mealTimes.get(s.getMealPlanId());
        if (mealTime == null) return null;
        return toTime(toMinutes(mealTime) + offsetOf(s));
    }

    /*
     * Auto Shift: 식후 약은 실제 식사 완료 시각 + offsetMinutes로 다시 계산
     * 제외: 식사 무관(고정 시각) 약, 식전 약, 결식, 실제 식사 시각이 없는 경우
     */
    private String shiftedTime(DoseSlot s, String planned) {
        if (!isShiftTarget(s)) return planned;
        String actual = actualMealTimes.get(s.getMealPlanId());
        if (actual == null) return planned;
        return toTime(toMinutes(actual) + offsetOf(s));
    }

    private boolean isShiftTarget(DoseSlot s) {
        return "mealRelative".equals(s.getTimingType()) && offsetOf(s) >= 0;
    }

    private int offsetOf(DoseSlot s) {
        return s.getOffsetMinutes() != null ? s.getOffsetMinutes() : 0;
    }

    // ---------- 화면 표시 ----------

    private void showItems() {
        b.medListContainer.removeAllViews();
        int done = 0, unchecked = 0, pending = 0;

        for (DoseItem item : items) {
            ItemMedicationBinding card =
                    ItemMedicationBinding.inflate(getLayoutInflater(), b.medListContainer, false);

            card.tvName.setText(item.drugName != null ? item.drugName : "이름 없는 약");
            card.tvCondition.setText(conditionText(item.slot));

            if (isTaken(item)) {
                done++;
                setChip(card, "완료", R.drawable.mc_chip_mint, R.color.mc_primary);
                String takenAt = item.record.getTakenAt() != null ? "   복용 " + toTime(item.record.getTakenAt()) : "";
                card.tvTimeInfo.setText(item.time + takenAt);
                String recorder = item.record.getCreatedByUid();
                boolean byGuardian = recorder != null
                        && FirebaseAuth.getInstance().getCurrentUser() != null
                        && !recorder.equals(FirebaseAuth.getInstance().getCurrentUser().getUid());
                card.tvTake.setText(byGuardian ? "✓ 보호자가 복용 완료로 기록함" : "✓ 복용 완료 기록됨");
                card.tvTake.setTextColor(ContextCompat.getColor(this, R.color.mc_muted));
            } else {
                if (toMinutes(item.time) <= nowMinutes()) {
                    unchecked++;
                    setChip(card, "미확인", R.drawable.mc_chip_amber, R.color.mc_amber);
                } else {
                    pending++;
                    setChip(card, "예정", R.drawable.mc_chip_gray, R.color.mc_muted);
                }
                card.tvTimeInfo.setText(timeInfo(item));
                card.tvTake.setOnClickListener(v -> takeDose(item));
            }

            card.getRoot().setOnLongClickListener(v -> {
                askEditOrStop(item);
                return true;
            });
            b.medListContainer.addView(card.getRoot());
        }

        b.tvDoneCount.setText(String.valueOf(done));
        b.tvUncheckedCount.setText(String.valueOf(unchecked));
        b.tvPendingCount.setText(String.valueOf(pending));
        b.tvMedCount.setText(plans.size() + "개");
        b.tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private String timeInfo(DoseItem item) {
        DoseSlot s = item.slot;
        if ("fixed".equals(s.getTimingType())) return item.time + "   시각 고정";

        String mealId = s.getMealPlanId();
        if (skippedMeals.contains(mealId)) {
            return item.time + "   " + mealNameOf(mealId) + " 결식 · 원래 시각 유지";
        }
        if (!item.time.equals(item.plannedTime)) {
            return item.time + "   Auto Shift · 식사 " + actualMealTimes.get(mealId)
                    + " 기준 (원래 " + item.plannedTime + ")";
        }
        return item.time + "   식사 " + mealTimes.get(mealId);
    }

    private String conditionText(DoseSlot s) {
        if ("fixed".equals(s.getTimingType())) return "매일 " + s.getLocalTime() + " · 식사 무관";
        int offset = offsetOf(s);
        String when = offset < 0 ? "식전" : "식후";
        return mealNameOf(s.getMealPlanId()) + " " + when + " " + Math.abs(offset) + "분";
    }

    private String mealNameOf(String mealPlanId) {
        String name = mealNames.get(mealPlanId);
        return name != null ? name : "";
    }

    private void setChip(ItemMedicationBinding card, String text, int bgRes, int colorRes) {
        card.tvStatus.setText(text);
        card.tvStatus.setBackgroundResource(bgRes);
        card.tvStatus.setTextColor(ContextCompat.getColor(this, colorRes));
    }

    private boolean isTaken(DoseItem item) {
        return item.record != null && "taken".equals(item.record.getStatus());
    }

    // ---------- 복약 알림 ----------

    /*
     * 오늘 남은 약마다 알림 예약 (Auto Shift 적용된 시각 기준)
     * 식사 완료로 시각이 바뀌면 화면을 다시 불러오면서 같은 약의 알림을 새 시각으로 덮어씀
     * 이미 먹은 약, 시각이 지난 약, 알림을 끈 약은 예약 취소
     */
    private void scheduleAlarms() {
        // 식사 알림: 아직 기록 안 한 식사만 예정 시각에 알림
        for (String mealId : mealTimes.keySet()) {
            boolean recorded = actualMealTimes.containsKey(mealId) || skippedMeals.contains(mealId);
            if (!recorded && toMinutes(mealTimes.get(mealId)) > nowMinutes()) {
                MedicationAlarmReceiver.scheduleMeal(this, mealId, mealNameOf(mealId), mealTimes.get(mealId));
            } else {
                MedicationAlarmReceiver.cancelMeal(this, mealId);
            }
        }

        for (DoseItem item : items) {
            String planId = item.plan.getPlanId(), slotId = item.slot.getSlotId();
            // 결식한 끼니의 식후 약은 빈속 복용을 막기 위해 알림 취소
            boolean skippedAfterMeal = isShiftTarget(item.slot) && skippedMeals.contains(item.slot.getMealPlanId());
            if (isTaken(item) || skippedAfterMeal || !MedicationAlarmReceiver.isOn(item.plan)
                    || toMinutes(item.time) <= nowMinutes()) {
                MedicationAlarmReceiver.cancel(this, planId, slotId);
            } else {
                MedicationAlarmReceiver.schedule(this, planId, slotId, item.drugName,
                        conditionText(item.slot) + " · " + item.time, item.time);
            }
        }
    }

    // ---------- 약 수정 · 복용 중단 (카드를 길게 누르기) ----------

    private void askEditOrStop(DoseItem item) {
        String name = item.drugName != null ? item.drugName : "이 약";
        new MaterialAlertDialogBuilder(this)
                .setTitle(name)
                .setItems(new String[]{"복용 조건 수정", "복용 중단 (목록에서 삭제)"}, (dialog, which) -> {
                    if (which == 0) {
                        Intent intent = new Intent(this, MedicationSetupActivity.class);
                        intent.putExtra("planId", item.plan.getPlanId());
                        startActivity(intent);
                    } else {
                        confirmStop(item.plan, name);
                    }
                })
                .show();
    }

    private void confirmStop(MedicationPlans plan, String name) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("복용 중단")
                .setMessage(name + " 복용을 중단할까요?\n지금까지의 복약 기록은 그대로 남습니다.")
                .setPositiveButton("중단", (dialog, which) -> {
                    // 팀 DB 코드: 계획을 stopped로 바꾸고 이력은 보존
                    new MedicationPlanRepository(getUid()).deletePlan(plan.getPlanId())
                            .addOnSuccessListener(v -> {
                                for (DoseSlot s : plan.getDoseSlots()) {
                                    MedicationAlarmReceiver.cancel(this, plan.getPlanId(), s.getSlotId());
                                }
                                toast("복용을 중단했습니다");
                                loadAll();
                            })
                            .addOnFailureListener(this::showError);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // ---------- 식사 완료 · 결식 ----------

    // 1단계: 어느 식사인지 고르기
    private void askMeal(String action) {
        List<String> ids = new ArrayList<>(mealTimes.keySet());
        if (ids.isEmpty()) {
            toast("식사 계획이 없습니다. 먼저 약을 등록하세요.");
            return;
        }
        Collections.sort(ids, (x, y) -> mealTimes.get(x).compareTo(mealTimes.get(y)));

        String[] labels = new String[ids.size()];
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            MealRecord r = mealRecordMap.get(id);
            String state = r == null ? "" : "completed".equals(r.getStatus()) ? " · 완료"
                    : "skipped".equals(r.getStatus()) ? " · 결식" : "";
            labels[i] = mealNameOf(id) + " (" + mealTimes.get(id) + ")" + state;
        }

        boolean done = "done".equals(action);
        new MaterialAlertDialogBuilder(this)
                .setTitle(done ? "어느 식사를 마쳤나요?" : "어느 식사를 걸렀나요?")
                .setItems(labels, (dialog, which) -> {
                    String mealId = ids.get(which);
                    if (done) askMealTime(mealId);
                    else saveMealSkipped(mealId);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // 2단계: 식사를 마친 시각 고르기 (시연할 때 원하는 시각을 넣을 수 있도록 직접 선택도 제공)
    private void askMealTime(String mealId) {
        String now = toTime(nowMinutes());
        new MaterialAlertDialogBuilder(this)
                .setTitle(mealNameOf(mealId) + " 식사를 마친 시각")
                .setItems(new String[]{"지금 (" + now + ")", "직접 선택"}, (dialog, which) -> {
                    if (which == 0) {
                        previewShift(mealId, now);
                    } else {
                        TimeWheel.show(this, mealNameOf(mealId) + " 식사를 마친 시각", now,
                                time -> previewShift(mealId, time));
                    }
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // 3단계: 바뀔 복용 시각을 보여주고 확인받기
    private void previewShift(String mealId, String actual) {
        StringBuilder changes = new StringBuilder();
        for (DoseItem item : items) {
            DoseSlot s = item.slot;
            if (!mealId.equals(s.getMealPlanId()) || !isShiftTarget(s) || isTaken(item)) continue;
            String shifted = toTime(toMinutes(actual) + offsetOf(s));
            if (shifted.equals(item.plannedTime)) continue;
            changes.append("· ").append(item.drugName != null ? item.drugName : "약")
                    .append("  ").append(item.plannedTime).append(" → ").append(shifted).append("\n");
        }

        if (changes.length() == 0) {
            saveMealDone(mealId, actual);
            return;
        }

        String message = mealNameOf(mealId) + " 식사를 " + actual + "에 마쳤어요.\n"
                + "식후 복용 시각을 실제 식사 시각에 맞춰 조정할까요?\n\n"
                + changes
                + "\n식사 무관 약, 식전 약, 이미 복용한 약은 조정하지 않습니다.";

        new MaterialAlertDialogBuilder(this)
                .setTitle("복약 시각 조정 (Auto Shift)")
                .setMessage(message)
                .setPositiveButton("조정", (d, w) -> saveMealDone(mealId, actual))
                .setNegativeButton("원래 시각 유지", (d, w) -> saveMealDone(mealId, null))
                .setNeutralButton("취소", null)
                .show();
    }

    /*
     * 식사 완료 저장. actual이 있으면 실제 식사 시각을 함께 저장해 Auto Shift가 적용되고,
     * null이면 식사 여부만 저장해 복용 시각은 원래대로 유지된다.
     */
    private void saveMealDone(String mealId, String actual) {
        Timestamp completedAt = actual != null ? toTimestamp(actual) : null;
        mealRecords.saveRecord(mealId, today, true)
                .onSuccessTask(id -> mealRecords.getRecords(today))
                .onSuccessTask(list -> {
                    MealRecord saved = findMealRecord(list, mealId);
                    return mealRecords.correctRecord(saved, true, completedAt, saved.getNote());
                })
                .addOnSuccessListener(rev -> {
                    toast(actual != null ? mealNameOf(mealId) + " 식사 완료 · 복용 시각을 조정했어요"
                            : mealNameOf(mealId) + " 식사 완료를 기록했어요");
                    loadAll();
                })
                .addOnFailureListener(this::showError);
    }

    private void saveMealSkipped(String mealId) {
        mealRecords.saveRecord(mealId, today, false)
                .addOnSuccessListener(id -> {
                    toast(mealNameOf(mealId) + " 결식으로 기록했어요. 식후 약 복용은 의료진 안내를 따르세요.");
                    loadAll();
                })
                .addOnFailureListener(this::showError);
    }

    private MealRecord findMealRecord(List<MealRecord> list, String mealId) {
        for (MealRecord r : list) {
            if (mealId.equals(r.getMealPlanId())) return r;
        }
        throw new IllegalStateException("저장한 식사 기록을 찾을 수 없습니다.");
    }

    // ---------- 복용 완료 ----------

    // 김민준 님의 MedicationRecordRepository로 저장 (기록 id·통계 형식을 팀 설계와 맞춤)
    private void takeDose(DoseItem item) {
        Task<MedicationRecord> recordTask;
        if (item.record != null) {
            recordTask = Tasks.forResult(item.record);
        } else {
            String planId = item.plan.getPlanId();
            String slotId = item.slot.getSlotId();
            recordTask = doseRecords.saveRecord(planId, slotId, today, true)
                    .onSuccessTask(id -> doseRecords.getRecords(today))
                    .onSuccessTask(list -> {
                        for (MedicationRecord r : list) {
                            if (planId.equals(r.getPlanId()) && slotId.equals(r.getSlotId())) return Tasks.forResult(r);
                        }
                        return Tasks.forException(new IllegalStateException("저장한 복약 기록을 찾을 수 없습니다."));
                    });
        }

        // 실제 복용 시각을 함께 남긴다
        recordTask
                .onSuccessTask(r -> doseRecords.correctRecord(r, true, Timestamp.now(), r.getNote()))
                .addOnSuccessListener(rev -> loadAll())
                .addOnFailureListener(this::showError);
    }

    private void confirmTakeAll() {
        List<DoseItem> due = new ArrayList<>();
        for (DoseItem item : items) {
            if (!isTaken(item) && toMinutes(item.time) <= nowMinutes()) due.add(item);
        }
        if (due.isEmpty()) {
            toast("지금 복용 완료로 기록할 약이 없습니다");
            return;
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("복용 완료 기록")
                .setMessage("복용 시간이 지난 약 " + due.size() + "개를 모두 복용 완료로 기록할까요?")
                .setPositiveButton("기록", (dialog, which) -> {
                    for (DoseItem item : due) takeDose(item);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // ---------- 날짜·시간 계산 ----------

    // 월요일 1 ~ 일요일 7 (설계 문서 기준)
    private int todayDayOfWeek() {
        int dow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK);  // 일요일 1 ~ 토요일 7
        return (dow + 5) % 7 + 1;
    }

    private String timeForToday(List<MealScheduleEntry> schedule) {
        if (schedule == null) return null;
        int dow = todayDayOfWeek();
        for (MealScheduleEntry e : schedule) {
            if (e.getDaysOfWeek() != null && e.getDaysOfWeek().contains(dow)) return e.getLocalTime();
        }
        return null;
    }

    private Timestamp toTimestamp(String hhmm) {
        Calendar c = Calendar.getInstance();
        int m = toMinutes(hhmm);
        c.set(Calendar.HOUR_OF_DAY, m / 60);
        c.set(Calendar.MINUTE, m % 60);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return new Timestamp(c.getTime());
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

    private void showError(Exception e) {
        Log.e("MedicationManagement", "오류", e);
        toast("처리 실패: " + e.getMessage());
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }
}
