package com.example.mealcare;

import android.app.TimePickerDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.mealcare.data.MedicationPlanRepository;
import com.example.mealcare.data.MedicationRecordRepository;
import com.example.mealcare.data.model.MedicationPlans;
import com.example.mealcare.data.model.MedicationRecord;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.Timestamp;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class ProxyRecordActivity extends AppCompatActivity {

    private MedicationRecordRepository records;
    private String patientUid;
    private String today;

    private TextView tvDrug, tvTime, chipTaken, chipNotTaken;
    private Button btnSave;

    private List<TodayDose> doses = new ArrayList<>();
    private TodayDose selected;
    private boolean taken = true;
    private int hour, minute;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_proxy_record);

        patientUid = getIntent().getStringExtra("patientUid");
        records = new MedicationRecordRepository(patientUid);
        today = new SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(new Date());

        tvDrug = findViewById(R.id.tvDrug);
        tvTime = findViewById(R.id.tvTime);
        chipTaken = findViewById(R.id.chipTaken);
        chipNotTaken = findViewById(R.id.chipNotTaken);
        btnSave = findViewById(R.id.btnSave);

        TextView tvPatientName = findViewById(R.id.tvPatientName);
        tvPatientName.setText(getIntent().getStringExtra("patientName") + " · 환자");
        TextView tvDate = findViewById(R.id.tvDate);
        tvDate.setText(new SimpleDateFormat("yyyy년 M월 d일", Locale.KOREA).format(new Date()));

        Calendar now = Calendar.getInstance();
        hour = now.get(Calendar.HOUR_OF_DAY);
        minute = now.get(Calendar.MINUTE);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnCancel).setOnClickListener(v -> finish());
        tvDrug.setOnClickListener(v -> showDrugDialog());
        tvTime.setOnClickListener(v -> showTimeDialog());
        chipTaken.setOnClickListener(v -> setTaken(true));
        chipNotTaken.setOnClickListener(v -> setTaken(false));
        btnSave.setOnClickListener(v -> save());

        setTaken(true);
        loadDoses();
    }

    private void loadDoses() {
        btnSave.setEnabled(false);
        Task<List<MedicationPlans>> plansTask = new MedicationPlanRepository(patientUid).getPlans();
        Task<List<MedicationRecord>> recordsTask = records.getRecords(today);

        Tasks.whenAllSuccess(plansTask, recordsTask).addOnSuccessListener(result -> {
            doses.clear();
            for (TodayDose d : TodayDose.build(plansTask.getResult(), recordsTask.getResult(), today)) {
                if (d.record == null) doses.add(d);
            }
            if (doses.isEmpty()) {
                tvDrug.setText("오늘 기록할 약이 없습니다.");
                return;
            }

            String planId = getIntent().getStringExtra("planId");
            String slotId = getIntent().getStringExtra("slotId");
            selectDose(doses.get(0));
            for (TodayDose d : doses) {
                if (d.planId.equals(planId) && d.slotId.equals(slotId)) {
                    selectDose(d);
                }
            }
        }).addOnFailureListener(e -> tvDrug.setText("약 정보를 불러오지 못했습니다."));
    }

    private void showDrugDialog() {
        if (doses.isEmpty()) return;
        String[] items = new String[doses.size()];
        for (int i = 0; i < doses.size(); i++) {
            items[i] = doses.get(i).drugName + " (" + doses.get(i).time + ")";
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("기록할 약")
                .setItems(items, (dialog, which) -> selectDose(doses.get(which)))
                .show();
    }

    private void selectDose(TodayDose d) {
        selected = d;
        tvDrug.setText(d.drugName + " (" + d.time + ")");
        btnSave.setEnabled(true);
    }

    private void showTimeDialog() {
        new TimePickerDialog(this, (view, h, m) -> {
            hour = h;
            minute = m;
            updateButton();
        }, hour, minute, true).show();
    }

    private void setTaken(boolean value) {
        taken = value;
        if (taken) {
            chipTaken.setBackgroundResource(R.drawable.mc_chip_mint);
            chipTaken.setTextColor(ContextCompat.getColor(this, R.color.mc_primary));
            chipNotTaken.setBackgroundResource(R.drawable.mc_chip_gray);
            chipNotTaken.setTextColor(ContextCompat.getColor(this, R.color.mc_muted));
        } else {
            chipNotTaken.setBackgroundResource(R.drawable.mc_chip_mint);
            chipNotTaken.setTextColor(ContextCompat.getColor(this, R.color.mc_primary));
            chipTaken.setBackgroundResource(R.drawable.mc_chip_gray);
            chipTaken.setTextColor(ContextCompat.getColor(this, R.color.mc_muted));
        }
        findViewById(R.id.timeSection).setVisibility(taken ? View.VISIBLE : View.GONE);
        updateButton();
    }

    private void updateButton() {
        String time = String.format(Locale.KOREA, "%02d:%02d", hour, minute);
        tvTime.setText(time);
        if (taken) {
            btnSave.setText("✓ 복약 완료 · " + time + "으로 대리 기록");
        } else {
            btnSave.setText("미복용으로 대리 기록");
        }
    }

    private void save() {
        if (selected == null) return;

        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0);
        if (taken && c.getTime().after(new Date())) {
            Toast.makeText(this, "지금보다 늦은 시간은 선택할 수 없습니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        Timestamp takenAt = new Timestamp(c.getTime());
        String planId = selected.planId;
        String slotId = selected.slotId;
        btnSave.setEnabled(false);

        Task<?> task;
        if (taken) {
            task = records.saveRecord(planId, slotId, today, true)
                    .onSuccessTask(id -> records.getRecords(today)
                            .onSuccessTask(list -> {
                                for (MedicationRecord r : list) {
                                    if (id.equals(r.getRecordId())) {
                                        return records.correctRecord(r, true, takenAt, r.getNote());
                                    }
                                }
                                return Tasks.forResult(0);
                            }));
        } else {
            task = records.saveRecord(planId, slotId, today, false);
        }

        task.addOnSuccessListener(r -> {
            Toast.makeText(this, "대리 기록이 저장되었습니다.", Toast.LENGTH_SHORT).show();
            finish();
        }).addOnFailureListener(e -> {
            btnSave.setEnabled(true);
            Toast.makeText(this, "저장 실패: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        });
    }
}
