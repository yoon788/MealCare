package com.example.mealcare;

import android.app.Activity;
import android.content.Intent;
import android.widget.Toast;

import com.example.mealcare.community.CommunityMainActivity;
import com.google.firebase.auth.FirebaseAuth;

// 복약 관리·기록 화면의 아래 탭 이동
// 홈을 제외한 화면끼리 이동할 때는 지금 화면을 닫아서, 홈 위에 화면이 계속 쌓이지 않게 함
public class BottomNav {

    public static void goHome(Activity from, boolean guardian) {
        Intent intent = new Intent(from, guardian ? GuardianHomeActivity.class : PatientHomeActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        from.startActivity(intent);
        from.finish();
    }

    public static void goMedication(Activity from, boolean guardian) {
        if (guardian) {
            Toast.makeText(from, "보호자는 홈에서 환자의 복약 현황을 확인할 수 있어요.", Toast.LENGTH_SHORT).show();
            return;
        }
        from.startActivity(new Intent(from, MedicationManagementActivity.class));
        from.finish();
    }

    public static void goCommunity(Activity from) {
        CommunityMainActivity.openFromHome(from, FirebaseAuth.getInstance().getUid());
        from.finish();
    }

    // patientUid: 보호자가 볼 환자 UID (환자 본인이면 null)
    public static void goRecord(Activity from, String patientUid) {
        Intent intent = new Intent(from, DailyRecordActivity.class);
        if (patientUid != null) intent.putExtra("patientUid", patientUid);
        from.startActivity(intent);
        from.finish();
    }
}
