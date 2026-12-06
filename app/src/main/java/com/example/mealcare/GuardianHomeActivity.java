package com.example.mealcare;

import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.mealcare.community.CommunityMainActivity;
import com.example.mealcare.data.CareLinkRepository;
import com.example.mealcare.data.MealRecordRepository;
import com.example.mealcare.data.MedicationRecordRepository;
import com.example.mealcare.data.UserRepository;
import com.example.mealcare.data.model.CareLink;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class GuardianHomeActivity extends AppCompatActivity {

    private final UserRepository users = new UserRepository();
    private final CareLinkRepository careLinks = new CareLinkRepository();
    private TextView tvWelcome, tvPatients, btnLink;
    private List<CareLink> myLinks = new ArrayList<>();
    private TextView tvMealCount, tvMedUnconfirmed;
    private ListenerRegistration mealListener, medListener;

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

        // 연결된 환자가 없어도 보호자 본인 계정으로 게시글 목록을 엽니다.
        findViewById(R.id.navCommunity).setOnClickListener(v ->
                CommunityMainActivity.openFromHome(this, uid));

        users.getNickname(uid).addOnSuccessListener(name ->
                tvWelcome.setText(name + "님, 안녕하세요"));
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
        loadPatients(); // 연결 화면에서 돌아올 때마다 새로고침
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopListening();
    }

    private void loadPatients() {
        careLinks.getMyCareLinks()
                .addOnSuccessListener(links -> {
                    myLinks = links;

                    if (links.isEmpty()) {
                        tvPatients.setText("아직 연결된 환자가 없습니다. 초대 코드를 입력하세요.");
                        btnLink.setText("연결하기");

                        tvMealCount.setText("-");
                        tvMedUnconfirmed.setText("-");

                        stopListening();
                        return;
                    }
                    loadSummary((links.get(0)));
                    listenToday(links.get(0));

                    List<Task<String>> tasks = new ArrayList<>();
                    for (CareLink link : links) {
                        tasks.add(users.getNickname(link.getPatientUid()));
                    }
                    Tasks.<String>whenAllSuccess(tasks).addOnSuccessListener(names -> {
                        tvPatients.setText(String.join(", ", names) + " · 식사와 복약 기록을 공유 중입니다.");
                        btnLink.setText("연결 해제");
                    });
                });
    }

    private void loadSummary(CareLink link) {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
        String patientUid = link.getPatientUid();

        if(Boolean.TRUE.equals(link.getPermissions().getReadMeals())) {
            new MealRecordRepository(patientUid).getStatistics(today, today)
                    .addOnSuccessListener(stats -> {
                        tvMealCount.setText(stats.getCompletedCount() + "회");
                    });
        } else {
            tvMealCount.setText("권한 없음");
        }

        if(Boolean.TRUE.equals(link.getPermissions().getReadMedications())) {
            new MedicationRecordRepository(patientUid).getStatistics(today, today)
                    .addOnSuccessListener(stats -> {
                        tvMedUnconfirmed.setText(stats.getUnconfirmedCount() + "회");
                    });
        } else {
            tvMedUnconfirmed.setText("권한 없음");
        }
    }

    private void listenToday(CareLink link) {
        stopListening();

        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());
        DocumentReference patient = FirebaseFirestore.getInstance()
                .collection("patients").document(link.getPatientUid());

        if(Boolean.TRUE.equals(link.getPermissions().getReadMeals())) {
            mealListener = patient.collection("mealRecords")
                    .whereEqualTo("scheduleDate", today)
                    .addSnapshotListener((snapshots, e) -> {
                        if (e != null) return;
                        loadSummary(link);
                    });
        }

        if (Boolean.TRUE.equals(link.getPermissions().getReadMedications())) {
            medListener = patient.collection("medicationRecords")
                    .whereEqualTo("scheduleDate", today)
                    .addSnapshotListener((snapshots, e) -> {
                        if (e != null) return;
                        loadSummary(link);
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
}
