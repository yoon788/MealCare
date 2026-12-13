package com.example.mealcare;

import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.mealcare.community.CommunityMainActivity;
import com.example.mealcare.data.CareLinkRepository;
import com.example.mealcare.data.MealRecordRepository;
import com.example.mealcare.data.MedicationPlanRepository;
import com.example.mealcare.data.MedicationRecordRepository;
import com.example.mealcare.data.UserRepository;
import com.example.mealcare.data.model.CareLink;
import com.example.mealcare.data.model.MealRecord;
import com.example.mealcare.data.model.MedicationPlans;
import com.example.mealcare.data.model.MedicationRecord;
import com.example.mealcare.data.model.Permission;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Source;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class GuardianHomeActivity extends AppCompatActivity {

    private final UserRepository users = new UserRepository();
    private final CareLinkRepository careLinks = new CareLinkRepository();
    private TextView tvWelcome, tvPatients, btnLink;
    private List<CareLink> myLinks = new ArrayList<>();
    private TextView tvMealCount, tvMedUnconfirmed;
    private ListenerRegistration mealListener, medListener;
    private LinearLayout mealList, medList;
    private String patientName = "";
    private String guardianName = "보호자";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_guardian_home);

        String uid = FirebaseAuth.getInstance().getCurrentUser().getUid();
        tvWelcome = findViewById(R.id.tvWelcome);
        tvPatients = findViewById(R.id.tvPatients);
        btnLink = findViewById(R.id.btnLink);
        tvMealCount = findViewById(R.id.tvMealCount);
        tvMedUnconfirmed = findViewById(R.id.tvMedUnconfirmed);
        mealList = findViewById(R.id.mealList);
        medList = findViewById(R.id.medList);

        TextView tvDate = findViewById(R.id.tvDate);
        tvDate.setText(new SimpleDateFormat("yyyy년 M월 d일 EEEE", Locale.KOREA).format(new Date()));

        btnLink.setOnClickListener(v -> {
            if(myLinks.isEmpty()) {
                startActivity(new Intent(this, LinkPatientActivity.class));
            } else {
                showUnlinkDialog();
            }
        });
        findViewById(R.id.btnLogout).setOnClickListener(v -> AuthRouter.logout(this));

        findViewById(R.id.btnProxyMed).setOnClickListener(v -> openProxyRecord(null, null));

        findViewById(R.id.navCommunity).setOnClickListener(v ->
                CommunityMainActivity.openFromHome(this, uid));

        // 복약 알림 보내기 (김태희)
        findViewById(R.id.btnSendNudge).setOnClickListener(v -> askNudge());
        // 기록 탭: 연결된 환자의 식사·복약 기록 보기 (김태희)
        findViewById(R.id.navRecord).setOnClickListener(v -> {
            if (myLinks.isEmpty()) {
                Toast.makeText(this, "먼저 환자와 연결하세요.", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent intent = new Intent(this, DailyRecordActivity.class);
            intent.putExtra("patientUid", myLinks.get(0).getPatientUid());
            startActivity(intent);
        });

        users.getNickname(uid).addOnSuccessListener(name -> {
            guardianName = name;
            tvWelcome.setText(name + "님, 안녕하세요");
        });
    }

    private void showUnlinkDialog() {
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("연결 해제")
                .setMessage("환자와의 연결을 해제할까요? 더 이상 기록을 볼 수 없습니다.")
                .setPositiveButton("해제", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        unlink();
                    }
                })
                .setNegativeButton("취소", null)
                .create();
        dialog.show();
    }

    private void unlink() {
        String linkId = myLinks.get(0).getLinkId();
        careLinks.revokeLink(linkId).addOnSuccessListener(unused -> {
            Toast.makeText(this, "연결이 해제되었습니다.", Toast.LENGTH_SHORT).show();
            loadPatients();
        }).addOnFailureListener(e -> {
            Toast.makeText(this, "해제 실패: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadPatients();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopListening();
    }

    private void loadPatients() {
        careLinks.getMyCareLinks()
                .addOnSuccessListener(links -> showLinks(links, false))
                .addOnFailureListener(e -> loadCachedLinks());
    }

    private void loadCachedLinks() {
        String uid = FirebaseAuth.getInstance().getCurrentUser().getUid();
        FirebaseFirestore.getInstance().collection("careLinks")
                .whereEqualTo("caregiverUid", uid)
                .whereEqualTo("status", "active")
                .get(Source.CACHE)
                .addOnSuccessListener(snapshot -> {
                    List<CareLink> links = new ArrayList<>();
                    for (DocumentSnapshot doc : snapshot) {
                        CareLink link = doc.toObject(CareLink.class);
                        if (link == null || link.getPatientUid() == null) continue;
                        link.setLinkId(doc.getId());
                        Permission p = link.getPermissions() != null ? link.getPermissions() : new Permission();
                        p.setReadMeals(Boolean.TRUE.equals(p.getReadMeals()));
                        p.setReadMedications(Boolean.TRUE.equals(p.getReadMedications()));
                        p.setRecordMedication(p.getReadMedications() && Boolean.TRUE.equals(p.getRecordMedication()));
                        link.setPermissions(p);
                        links.add(link);
                    }
                    showLinks(links, true);
                })
                .addOnFailureListener(e ->
                        tvPatients.setText("네트워크에 연결할 수 없습니다. 연결 후 다시 시도하세요."));
    }

    private void showLinks(List<CareLink> links, boolean offline) {
        myLinks = links;

        if (links.isEmpty()) {
            tvPatients.setText(offline ? "오프라인 상태입니다. 네트워크 연결을 확인하세요."
                    : "아직 연결된 환자가 없습니다. 초대 코드를 입력하세요.");
            btnLink.setText("연결하기");

            tvMealCount.setText("-");
            tvMedUnconfirmed.setText("-");
            showText(mealList, "연결된 환자가 없습니다.");
            showText(medList, "연결된 환자가 없습니다.");

            stopListening();
            return;
        }
        loadSummary(links.get(0));
        loadMeals(links.get(0));
        loadMeds(links.get(0));
        listenToday(links.get(0));
        btnLink.setText("연결 해제");
        if (offline) {
            tvPatients.setText("오프라인 상태 · 마지막으로 저장된 기록을 표시합니다.");
        }

        List<Task<String>> tasks = new ArrayList<>();
        for (CareLink link : links) {
            tasks.add(users.getNickname(link.getPatientUid()));
        }
        Tasks.<String>whenAllSuccess(tasks).addOnSuccessListener(names -> {
            patientName = names.get(0);
            tvPatients.setText(String.join(", ", names)
                    + (offline ? " · 오프라인 (저장된 기록 표시 중)" : " · 식사와 복약 기록을 공유 중입니다."));
        });
    }

    private void loadSummary(CareLink link) {
        String today = today();
        String patientUid = link.getPatientUid();

        if(Boolean.TRUE.equals(link.getPermissions().getReadMeals())) {
            new MealRecordRepository(patientUid).getStatistics(today, today)
                    .addOnSuccessListener(stats -> {
                        tvMealCount.setText(stats.getCompletedCount() + "회");
                    })
                    .addOnFailureListener(e -> countMealsFromCache(patientUid, today));
        } else {
            tvMealCount.setText("권한 없음");
        }

        if(Boolean.TRUE.equals(link.getPermissions().getReadMedications())) {
            new MedicationRecordRepository(patientUid).getStatistics(today, today)
                    .addOnSuccessListener(stats -> {
                        tvMedUnconfirmed.setText(stats.getUnconfirmedCount() + "회");
                    })
                    .addOnFailureListener(e -> countMedsFromCache(patientUid, today));
        } else {
            tvMedUnconfirmed.setText("권한 없음");
        }
    }

    private void countMealsFromCache(String patientUid, String today) {
        new MealRecordRepository(patientUid).getRecords(today)
                .addOnSuccessListener(records -> {
                    int count = 0;
                    for (MealRecord r : records) {
                        if ("completed".equals(r.getStatus())) count++;
                    }
                    tvMealCount.setText(count + "회");
                })
                .addOnFailureListener(e -> tvMealCount.setText("-"));
    }

    private void countMedsFromCache(String patientUid, String today) {
        Task<List<MedicationPlans>> plansTask = new MedicationPlanRepository(patientUid).getPlans();
        Task<List<MedicationRecord>> recordsTask = new MedicationRecordRepository(patientUid).getRecords(today);
        Tasks.whenAllSuccess(plansTask, recordsTask)
                .addOnSuccessListener(result -> {
                    int count = 0;
                    for (TodayDose d : TodayDose.build(plansTask.getResult(), recordsTask.getResult(), today)) {
                        if (d.record == null) count++;
                    }
                    tvMedUnconfirmed.setText(count + "회");
                })
                .addOnFailureListener(e -> tvMedUnconfirmed.setText("-"));
    }

    private void loadMeals(CareLink link) {
        if(!Boolean.TRUE.equals(link.getPermissions().getReadMeals())) {
            showText(mealList, "식사 기록 조회 권한이 없습니다.");
            return;
        }
        new MealRecordRepository(link.getPatientUid()).getRecords(today())
                .addOnSuccessListener(records -> {
                    mealList.removeAllViews();
                    for (MealRecord r : records) {
                        String name = "식사";
                        if (r.getMealSnapshot() != null) {
                            name = TodayDose.mealName((String) r.getMealSnapshot().get("mealType"));
                        }
                        if ("completed".equals(r.getStatus())) {
                            String time = r.getCompletedAt() != null ? hhmm(r.getCompletedAt()) : hhmm(r.getScheduledAt());
                            addCard(mealList, R.drawable.mc_ic_clock, name, "완료 · " + time, "확인됨", true);
                        } else if ("skipped".equals(r.getStatus())) {
                            addCard(mealList, R.drawable.mc_ic_clock, name, "결식 · 예정 " + hhmm(r.getScheduledAt()), "결식", false);
                        }
                    }
                    if (mealList.getChildCount() == 0) {
                        showText(mealList, "오늘 아직 기록된 식사가 없습니다.");
                    }
                });
    }

    private void loadMeds(CareLink link) {
        if(!Boolean.TRUE.equals(link.getPermissions().getReadMedications())) {
            showText(medList, "복약 기록 조회 권한이 없습니다.");
            return;
        }
        String today = today();
        Task<List<MedicationPlans>> plansTask = new MedicationPlanRepository(link.getPatientUid()).getPlans();
        Task<List<MedicationRecord>> recordsTask = new MedicationRecordRepository(link.getPatientUid()).getRecords(today);

        Tasks.whenAllSuccess(plansTask, recordsTask).addOnSuccessListener(result -> {
            medList.removeAllViews();
            for (TodayDose d : TodayDose.build(plansTask.getResult(), recordsTask.getResult(), today)) {
                MedicationRecord r = d.record;
                if (r == null) {
                    View card = addCard(medList, R.drawable.mc_ic_pill, d.drugName, d.time, "대기", false);
                    card.setOnClickListener(v -> openProxyRecord(d.planId, d.slotId));
                } else if ("taken".equals(r.getStatus())) {
                    String time = r.getTakenAt() != null ? hhmm(r.getTakenAt()) + " · " : "";
                    addCard(medList, R.drawable.mc_ic_pill, d.drugName, time + "복용 완료" + proxyText(r), "완료", true);
                } else if ("notTaken".equals(r.getStatus())) {
                    addCard(medList, R.drawable.mc_ic_pill, d.drugName, d.time + " · 미복용" + proxyText(r), "미복용", false);
                } else {
                    addCard(medList, R.drawable.mc_ic_pill, d.drugName, d.time, "미확인", false);
                }
            }
            if (medList.getChildCount() == 0) {
                showText(medList, "오늘 예정된 복약이 없습니다.");
            }
        });
    }

    private String proxyText(MedicationRecord r) {
        if (r.getCreatedByUid() != null && !r.getCreatedByUid().equals(r.getPatientUid())) {
            return " (보호자 기록)";
        }
        return "";
    }

    private void openProxyRecord(String planId, String slotId) {
        if (myLinks.isEmpty()) {
            Toast.makeText(this, "먼저 환자와 연결하세요.", Toast.LENGTH_SHORT).show();
            return;
        }
        CareLink link = myLinks.get(0);
        if (!Boolean.TRUE.equals(link.getPermissions().getRecordMedication())) {
            Toast.makeText(this, "환자가 대리 기록을 허용하지 않았습니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, ProxyRecordActivity.class);
        intent.putExtra("patientUid", link.getPatientUid());
        intent.putExtra("patientName", patientName);
        intent.putExtra("planId", planId);
        intent.putExtra("slotId", slotId);
        startActivity(intent);
    }

    private View addCard(LinearLayout parent, int icon, String title, String sub, String chip, boolean done) {
        View card = getLayoutInflater().inflate(R.layout.item_guardian_status, parent, false);
        ((ImageView) card.findViewById(R.id.ivIcon)).setImageResource(icon);
        ((TextView) card.findViewById(R.id.tvTitle)).setText(title);
        ((TextView) card.findViewById(R.id.tvSub)).setText(sub);

        TextView tvChip = card.findViewById(R.id.tvChip);
        tvChip.setText(chip);
        if (done) {
            tvChip.setBackgroundResource(R.drawable.mc_chip_mint);
            tvChip.setTextColor(ContextCompat.getColor(this, R.color.mc_primary));
        } else {
            tvChip.setBackgroundResource(R.drawable.mc_chip_gray);
            tvChip.setTextColor(ContextCompat.getColor(this, R.color.mc_muted));
        }
        parent.addView(card);
        return card;
    }

    private void showText(LinearLayout parent, String text) {
        parent.removeAllViews();
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(ContextCompat.getColor(this, R.color.mc_muted));
        tv.setPadding(0, 0, 0, 24);
        parent.addView(tv);
    }

    private String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
    }

    private String hhmm(Timestamp t) {
        if (t == null) return "";
        return new SimpleDateFormat("HH:mm", Locale.KOREA).format(t.toDate());
    }

    private void listenToday(CareLink link) {
        stopListening();

        String today = today();
        DocumentReference patient = FirebaseFirestore.getInstance()
                .collection("patients").document(link.getPatientUid());

        if(Boolean.TRUE.equals(link.getPermissions().getReadMeals())) {
            mealListener = patient.collection("mealRecords")
                    .whereEqualTo("scheduleDate", today)
                    .addSnapshotListener((snapshots, e) -> {
                        if (e != null) return;
                        loadSummary(link);
                        loadMeals(link);
                    });
        }

        if (Boolean.TRUE.equals(link.getPermissions().getReadMedications())) {
            medListener = patient.collection("medicationRecords")
                    .whereEqualTo("scheduleDate", today)
                    .addSnapshotListener((snapshots, e) -> {
                        if (e != null) return;
                        loadSummary(link);
                        loadMeds(link);
                    });
        }
    }

    private void stopListening() {
        if(mealListener != null) {
            mealListener.remove();
            mealListener = null;
        }
        if(medListener != null) {
            medListener.remove();
            medListener = null;
        }
    }

    // ---------- 복약 알림 보내기 (김태희) ----------
    // patients/{환자}/nudges에 요청을 저장하면 환자 홈이 받아서 휴대폰 알림을 띄움

    private void askNudge() {
        if (myLinks.isEmpty()) {
            Toast.makeText(this, "먼저 환자와 연결하세요.", Toast.LENGTH_SHORT).show();
            return;
        }
        CareLink link = myLinks.get(0);
        if (!Boolean.TRUE.equals(link.getPermissions().getReadMedications())) {
            Toast.makeText(this, "복약 기록 조회 권한이 있어야 알림을 보낼 수 있습니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] messages = {"약 드실 시간이에요.", "식사하시고 약 챙겨 드세요.", "오늘 약 드셨는지 확인해 주세요."};
        new MaterialAlertDialogBuilder(this)
                .setTitle(patientName + "님에게 보낼 알림")
                .setItems(messages, (dialog, which) -> sendNudge(link.getPatientUid(), messages[which]))
                .setNegativeButton("취소", null)
                .show();
    }

    private void sendNudge(String patientUid, String message) {
        Map<String, Object> nudge = new HashMap<>();
        nudge.put("fromUid", FirebaseAuth.getInstance().getCurrentUser().getUid());
        nudge.put("fromName", guardianName);
        nudge.put("message", message);
        nudge.put("createdAt", FieldValue.serverTimestamp());

        FirebaseFirestore.getInstance().collection("patients").document(patientUid)
                .collection("nudges").add(nudge)
                .addOnSuccessListener(ref ->
                        Toast.makeText(this, "알림을 보냈습니다.", Toast.LENGTH_SHORT).show())
                .addOnFailureListener(e ->
                        Toast.makeText(this, "알림 보내기 실패: " + e.getMessage(), Toast.LENGTH_SHORT).show());
    }
}
