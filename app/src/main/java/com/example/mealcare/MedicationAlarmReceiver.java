package com.example.mealcare;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.example.mealcare.data.model.MedicationPlans;

import java.util.Calendar;
import java.util.Map;

// 예약한 복용 시각이 되면 실행되어 휴대폰 알림을 띄움
// 복약 관리 화면과 환자 홈에서 같은 방식으로 예약하도록 예약·취소 함수도 여기에 모음
public class MedicationAlarmReceiver extends BroadcastReceiver {

    private static final String CHANNEL_ID = "medication";

    @Override
    public void onReceive(Context context, Intent intent) {
        show(context, intent.getIntExtra("notificationId", 0),
                intent.getStringExtra("drugName") + " 드실 시간이에요", intent.getStringExtra("detail"));
    }

    // 휴대폰 알림 띄우기. 누르면 복약 관리 화면이 열림
    public static void show(Context context, int id, String title, String text) {
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "복약 알림", NotificationManager.IMPORTANCE_HIGH);
            context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }

        Intent open = new Intent(context, MedicationManagementActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.mc_ic_pill)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(content);
        NotificationManagerCompat.from(context).notify(id, builder.build());
    }

    // 오늘 hhmm에 알림 예약. 같은 약·회차는 고유 번호가 같아서 다시 예약하면 기존 알림을 덮어씀
    public static void schedule(Context context, String planId, String slotId,
                                String drugName, String detail, String hhmm) {
        int id = alarmId(planId, slotId);
        Intent intent = new Intent(context, MedicationAlarmReceiver.class);
        intent.putExtra("notificationId", id);
        intent.putExtra("drugName", drugName != null ? drugName : "약");
        intent.putExtra("detail", detail);
        PendingIntent pi = PendingIntent.getBroadcast(context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String[] p = hhmm.split(":");
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, Integer.parseInt(p[0]));
        c.set(Calendar.MINUTE, Integer.parseInt(p[1]));
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);

        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.getTimeInMillis(), pi);
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.getTimeInMillis(), pi);
        }
    }

    public static void cancel(Context context, String planId, String slotId) {
        int id = alarmId(planId, slotId);
        Intent intent = new Intent(context, MedicationAlarmReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        ((AlarmManager) context.getSystemService(Context.ALARM_SERVICE)).cancel(pi);
    }

    public static boolean isOn(MedicationPlans p) {
        Map<String, Object> r = p.getReminderSettings();
        if (r == null) return false;
        // 예전에 저장한 약은 "enabled" 키를 사용
        return Boolean.TRUE.equals(r.get("alarmEnabled")) || Boolean.TRUE.equals(r.get("enabled"));
    }

    private static int alarmId(String planId, String slotId) {
        return (planId + "|" + slotId).hashCode();
    }
}
