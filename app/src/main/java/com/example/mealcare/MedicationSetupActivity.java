package com.example.mealcare;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.mealcare.data.DrugAPI;
import com.example.mealcare.data.MedicationPlanRepository;
import com.example.mealcare.data.model.DoseSlot;
import com.example.mealcare.data.model.Drug;
import com.example.mealcare.data.model.MealPlan;
import com.example.mealcare.data.model.MealScheduleEntry;
import com.example.mealcare.data.model.MedicationPlans;
import com.example.mealcare.databinding.Screen07MedicationSetupBinding;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.WriteBatch;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MedicationSetupActivity extends AppCompatActivity {

    private static final String TIME_ZONE = "Asia/Seoul";

    // 복용 조건 (화면의 식전 / 식후 / 식사 무관)
    private static final String BEFORE_MEAL = "before";
    private static final String AFTER_MEAL = "after";
    private static final String FIXED_TIME = "fixed";

    // 기본 식사 계획: {mealPlanId, 이름, 예정 시각}
    private static final String[][] DEFAULT_MEALS = {
            {"breakfast", "아침", "08:00"},
            {"lunch", "점심", "12:00"},
            {"dinner", "저녁", "18:30"}
    };

    private Screen07MedicationSetupBinding b;
    private FirebaseFirestore db;
    private String conditionType = AFTER_MEAL;
    private String sourceItemId;   // 검색으로 고른 약의 품목기준코드 (직접 입력이면 null)
    private MedicationPlans editPlan;  // 복약 관리에서 '복용 조건 수정'으로 들어온 경우의 기존 계획

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = Screen07MedicationSetupBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());

        db = FirebaseFirestore.getInstance();

        b.btnBack.setOnClickListener(v -> finish());
        b.btnSave.setOnClickListener(v -> saveMedication());
        b.chipBeforeMeal.setOnClickListener(v -> selectCondition(BEFORE_MEAL));
        b.chipAfterMeal.setOnClickListener(v -> selectCondition(AFTER_MEAL));
        b.chipNoMeal.setOnClickListener(v -> selectCondition(FIXED_TIME));
        b.etAlarmTime.setOnClickListener(v -> showTimePicker());

        b.tvSelectedMed.setText("등록할 약 · 이름을 입력하세요");
        b.etMedName.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                sourceItemId = null;   // 이름을 직접 고치면 검색으로 고른 약이 아님
                b.tvSelectedMed.setText("등록할 약 · " + s.toString().trim());
            }
        });

        selectCondition(AFTER_MEAL);

        b.btnSearchMed.setOnClickListener(v -> searchDrug());
        b.etMedName.setOnEditorActionListener((v, actionId, event) -> {
            searchDrug();   // 키보드의 검색 버튼
            return true;
        });

        String planId = getIntent().getStringExtra("planId");
        if (planId != null) loadPlanForEdit(planId);
    }

    // ---------- 복용 조건 수정 ----------

    // 기존 계획을 불러와 화면에 채움 (약 이름은 바꿀 수 없음)
    private void loadPlanForEdit(String planId) {
        new MedicationPlanRepository(getUid()).getPlan(planId)
                .addOnSuccessListener(plan -> {
                    editPlan = plan;
                    b.etMedName.setText(plan.getDrugName());
                    b.etMedName.setEnabled(false);
                    b.btnSearchMed.setVisibility(View.GONE);
                    b.tvSelectedMed.setText("수정할 약 · " + plan.getDrugName());
                    b.btnSave.setText("수정 저장");

                    List<DoseSlot> slots = plan.getDoseSlots();
                    DoseSlot first = slots.get(0);
                    if ("fixed".equals(first.getTimingType())) {
                        selectCondition(FIXED_TIME);
                        b.etAlarmTime.setText(first.getLocalTime());
                    } else {
                        int offset = first.getOffsetMinutes() != null ? first.getOffsetMinutes() : 0;
                        selectCondition(offset < 0 ? BEFORE_MEAL : AFTER_MEAL);
                        b.etOffsetMinutes.setText(String.valueOf(Math.abs(offset)));
                        b.cbBreakfast.setChecked(false);
                        b.cbLunch.setChecked(false);
                        b.cbDinner.setChecked(false);
                        for (DoseSlot slot : slots) {
                            if ("breakfast".equals(slot.getMealPlanId())) b.cbBreakfast.setChecked(true);
                            if ("lunch".equals(slot.getMealPlanId())) b.cbLunch.setChecked(true);
                            if ("dinner".equals(slot.getMealPlanId())) b.cbDinner.setChecked(true);
                        }
                    }
                    b.swAlarm.setChecked(MedicationAlarmReceiver.isOn(plan));
                })
                .addOnFailureListener(this::showError);
    }

    // 팀 DB 코드(updatePlan)로 복용 회차·알림만 바꿔 저장. 버전 이력은 팀 코드가 남김
    private void updateMedication(List<DoseSlot> slots) {
        // 끼니를 뺀 경우 그 회차 알림이 남지 않도록 기존 알림을 먼저 모두 취소
        for (DoseSlot old : editPlan.getDoseSlots()) {
            MedicationAlarmReceiver.cancel(this, editPlan.getPlanId(), old.getSlotId());
        }
        editPlan.setDoseSlots(slots);
        editPlan.configureReminder(b.swAlarm.isChecked(), 0, 0);
        new MedicationPlanRepository(getUid()).updatePlan(editPlan)
                .addOnSuccessListener(v -> {
                    toast("복용 조건을 수정했습니다");
                    finish();
                })
                .addOnFailureListener(this::showError);
    }

    // 로그인 전에는 테스트용 uid 사용
    private String getUid() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        return user != null ? user.getUid() : "test-patient";
    }

    private void selectCondition(String type) {
        conditionType = type;
        styleChip(b.chipBeforeMeal, BEFORE_MEAL.equals(type));
        styleChip(b.chipAfterMeal, AFTER_MEAL.equals(type));
        styleChip(b.chipNoMeal, FIXED_TIME.equals(type));

        // 식사 무관이면 끼니·N분 대신 알림 시각을 직접 고른다
        boolean fixed = FIXED_TIME.equals(type);
        b.cbBreakfast.setEnabled(!fixed);
        b.cbLunch.setEnabled(!fixed);
        b.cbDinner.setEnabled(!fixed);
        b.etOffsetMinutes.setEnabled(!fixed);
        b.etAlarmTime.setEnabled(fixed);
        b.etAlarmTime.setHint(fixed ? "눌러서 시각 선택" : "식사 시간 기준으로 자동 계산");
    }

    private void styleChip(TextView chip, boolean selected) {
        chip.setBackgroundResource(selected ? R.drawable.mc_chip_mint : R.drawable.mc_chip_gray);
        chip.setTextColor(ContextCompat.getColor(this,
                selected ? R.color.mc_primary : R.color.mc_muted));
    }

    private void showTimePicker() {
        String current = b.etAlarmTime.getText().toString();
        TimeWheel.show(this, "복용 시각", current.isEmpty() ? "09:00" : current,
                time -> b.etAlarmTime.setText(time));
    }

    private void saveMedication() {
        String name = b.etMedName.getText().toString().trim();
        if (name.isEmpty()) {
            toast("약 이름을 입력하세요");
            return;
        }
        List<DoseSlot> slots = makeDoseSlots();
        if (slots == null) return;
        if (editPlan != null) {
            updateMedication(slots);
            return;
        }

        DocumentReference patient = db.collection("patients").document(getUid());

        // 식사 계획이 하나도 없으면 기본 아침·점심·저녁 계획을 같이 저장
        patient.collection("mealPlans").get()
                .addOnSuccessListener(mealSnap -> {
                    WriteBatch batch = db.batch();

                    if (mealSnap.isEmpty()) {
                        for (String[] meal : DEFAULT_MEALS) {
                            batch.set(patient.collection("mealPlans").document(meal[0]),
                                    makeMealPlan(meal[0], meal[1], meal[2]));
                        }
                    }

                    // 직접 입력한 약만 약품 문서를 새로 만들고, 검색한 약은 품목기준코드로 연결
                    String drugId = null;
                    if (sourceItemId == null) {
                        DocumentReference drugRef = db.collection("drugs").document();
                        batch.set(drugRef, makeDrug(drugRef.getId(), name));
                        drugId = drugRef.getId();
                    }

                    DocumentReference planRef = patient.collection("medicationPlans").document();
                    batch.set(planRef, makePlan(planRef.getId(), drugId, name, slots));

                    // 세 가지를 한 번에 저장 (하나라도 실패하면 모두 저장 안 됨)
                    batch.commit()
                            .addOnSuccessListener(v -> {
                                toast("약이 등록되었습니다");
                                finish();
                            })
                            .addOnFailureListener(this::showError);
                })
                .addOnFailureListener(this::showError);
    }

    // 화면 입력값으로 회차 목록을 만든다. 입력이 잘못되면 null
    private List<DoseSlot> makeDoseSlots() {
        List<DoseSlot> slots = new ArrayList<>();

        if (FIXED_TIME.equals(conditionType)) {
            String time = b.etAlarmTime.getText().toString();
            if (time.isEmpty()) {
                toast("알림 시각을 선택하세요");
                return null;
            }
            DoseSlot s = newSlot("fixed");
            s.setTimingType("fixed");
            s.setLocalTime(time);
            slots.add(s);
            return slots;
        }

        int minutes = parseInt(b.etOffsetMinutes, -1);
        if (minutes < 0) {
            toast("복용 시간을 분 단위 숫자로 입력하세요");
            return null;
        }
        // 식전은 음수, 식후는 양수
        int offset = BEFORE_MEAL.equals(conditionType) ? -minutes : minutes;

        if (b.cbBreakfast.isChecked()) slots.add(mealSlot("breakfast", offset));
        if (b.cbLunch.isChecked()) slots.add(mealSlot("lunch", offset));
        if (b.cbDinner.isChecked()) slots.add(mealSlot("dinner", offset));

        if (slots.isEmpty()) {
            toast("대상 식사를 하나 이상 선택하세요");
            return null;
        }
        return slots;
    }

    private DoseSlot mealSlot(String mealPlanId, int offset) {
        DoseSlot s = newSlot(mealPlanId);
        s.setTimingType("mealRelative");
        s.setMealPlanId(mealPlanId);
        s.setOffsetMinutes(offset);
        return s;
    }

    private DoseSlot newSlot(String slotId) {
        DoseSlot s = new DoseSlot();
        s.setSlotId(slotId);
        s.setDoseAmount(1.0);   // 화면에 복용량 입력칸이 없어 1정으로 고정
        s.setDoseUnit("정");
        s.setDaysOfWeek(everyDay());
        return s;
    }

    private Drug makeDrug(String drugId, String name) {
        Drug d = new Drug();
        d.setDrugId(drugId);
        d.setProductName(name);
        d.setSource("manual");
        d.setCatalogStatus("active");
        Timestamp now = Timestamp.now();
        d.setCreatedAt(now);
        d.setUpdatedAt(now);
        return d;
    }

    private MedicationPlans makePlan(String planId, String drugId, String drugName, List<DoseSlot> slots) {
        MedicationPlans p = new MedicationPlans();
        p.setPlanId(planId);
        p.setPatientUid(getUid());
        p.setDrugId(drugId);
        p.setDrugName(drugName);
        p.setSourceItemId(sourceItemId);
        p.setStartDate(today());
        p.setTimeZone(TIME_ZONE);
        p.setDoseSlots(slots);
        p.configureReminder(b.swAlarm.isChecked(), 0, 0);   // 반복 알림은 제외 (한 번만 알림)
        p.setStatus("active");
        p.setVersion(1);
        // 생성·수정 시각이 같아야 팀 DB 코드가 첫 버전으로 보고 오늘 일정부터 적용함
        Timestamp now = Timestamp.now();
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        return p;
    }

    private MealPlan makeMealPlan(String mealPlanId, String mealName, String time) {
        MealScheduleEntry entry = new MealScheduleEntry();
        entry.setDaysOfWeek(everyDay());
        entry.setLocalTime(time);

        Map<String, Object> reminder = new HashMap<>();
        reminder.put("enabled", false);
        reminder.put("offsetMinutes", 0);

        MealPlan m = new MealPlan();
        m.setMealPlanId(mealPlanId);
        m.setPatientUid(getUid());
        m.setMealType(mealPlanId);
        m.setMealName(mealName);
        m.setWeeklySchedule(Collections.singletonList(entry));
        m.setTimeZone(TIME_ZONE);
        m.setStartDate(today());
        m.setReminderSettings(reminder);
        m.setStatus("active");
        m.setVersion(1);
        Timestamp now = Timestamp.now();
        m.setCreatedAt(now);
        m.setUpdatedAt(now);
        return m;
    }

    private List<Integer> everyDay() {
        return Arrays.asList(1, 2, 3, 4, 5, 6, 7);
    }

    private String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
    }

    private int parseInt(EditText et, int fallback) {
        try {
            return Integer.parseInt(et.getText().toString().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void showError(Exception e) {
        Log.e("MedicationSetup", "저장 실패", e);
        toast("저장 실패: " + e.getMessage());
    }

    // ---------- 약 검색 (식약처 API, DrugAPI 사용) ----------

    // 입력한 이름으로 검색 → 결과가 입력칸 바로 아래에 목록으로 나옴
    private void searchDrug() {
        String keyword = b.etMedName.getText().toString().trim();
        if (keyword.isEmpty()) {
            toast("약 이름을 입력하세요");
            return;
        }
        b.btnSearchMed.setEnabled(false);
        b.btnSearchMed.setText("검색 중");

        // 인터넷 요청은 화면 스레드에서 하면 앱이 멈추므로 별도 스레드에서 실행
        new Thread(() -> {
            List<Drug> found = null;
            try {
                found = new DrugAPI().searchByName(keyword);
            } catch (Exception e) {
                Log.e("MedicationSetup", "약 검색 실패", e);
            }
            List<Drug> drugs = found;
            runOnUiThread(() -> {
                b.btnSearchMed.setEnabled(true);
                b.btnSearchMed.setText("검색");
                showSearchResult(drugs);
            });
        }).start();
    }

    private void showSearchResult(List<Drug> drugs) {
        b.searchResultContainer.removeAllViews();
        b.searchResultContainer.setVisibility(View.VISIBLE);

        if (drugs == null || drugs.isEmpty()) {
            addResultRow(drugs == null ? "검색에 실패했어요. 입력한 이름 그대로 등록돼요." : "검색 결과가 없어요. 입력한 이름 그대로 등록돼요.", null);
            return;
        }
        for (Drug d : drugs) {
            addResultRow(d.getProductName() + (d.getCompanyName() != null ? "  ·  " + d.getCompanyName() : ""), d);
        }
    }

    private void addResultRow(String text, Drug drug) {
        TextView row = new TextView(this);
        row.setText(text);
        row.setTextSize(13);
        row.setPadding(24, 22, 24, 22);
        row.setTextColor(ContextCompat.getColor(this, drug != null ? R.color.mc_text : R.color.mc_muted));
        if (drug != null) row.setOnClickListener(v -> pickDrug(drug));
        b.searchResultContainer.addView(row);
    }

    // 결과를 고르면 약 이름이 채워지고 목록은 닫힘
    private void pickDrug(Drug d) {
        b.etMedName.setText(d.getProductName());
        sourceItemId = d.getSourceItemId();
        String company = d.getCompanyName();
        b.tvSelectedMed.setText("등록할 약 · " + d.getProductName() + (company != null ? " (" + company + ")" : ""));
        b.searchResultContainer.setVisibility(View.GONE);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
