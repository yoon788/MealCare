package com.example.mealcare;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.example.mealcare.data.model.MedicationPlans;

import java.util.Calendar;
import java.util.Map;

// 예약한 복용 시각·식사 시각이 되면 실행되어 휴대폰 알림을 띄움
// 복약 관리 화면과 환자 홈에서 같은 방식으로 예약하도록 예약·취소 함수도 여기에 모음
public class MedicationAlarmReceiver extends BroadcastReceiver {

    private static final String CHANNEL_ID = "medication";

    // ---------- 알림 설정 (홈의 🔔 알림 → 식사 알림 / 복약 알림 켜기·끄기, 휴대폰에 저장) ----------

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("alarm_settings", Context.MODE_PRIVATE);
    }

    public static boolean isMealAlarmOn(Context context) {
        return prefs(context).getBoolean("meal", true);
    }

    public static boolean isMedAlarmOn(Context context) {
        return prefs(context).getBoolean("med", true);
    }

    public static void setMealAlarmOn(Context context, boolean on) {
        prefs(context).edit().putBoolean("meal", on).apply();
    }

    public static void setMedAlarmOn(Context context, boolean on) {
        prefs(context).edit().putBoolean("med", on).apply();
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        int id = intent.getIntExtra("notificationId", 0);
        boolean meal = "meal".equals(intent.getStringExtra("type"));
        if (meal ? !isMealAlarmOn(context) : !isMedAlarmOn(context)) return;   // 그사이 알림을 껐으면 표시 안 함
        if (meal) {
            // 식사 시간 알림: 누르면 홈 화면 (식사 완료를 누르도록)
            show(context, id, "🍽 " + intent.getStringExtra("mealName") + " 드실 시간이에요",
                    "식사하시고 '식사 완료'를 눌러 주세요. 약 시간이 식사에 맞춰져요.", PatientHomeActivity.class);
        } else {
            show(context, id, "💊 약 드실 시간이에요",
                    shortName(intent.getStringExtra("drugName")) + " · " + intent.getStringExtra("detail"));
        }
    }

    // 휴대폰 알림 띄우기. 누르면 복약 관리 화면이 열림
    public static void show(Context context, int id, String title, String text) {
        show(context, id, title, text, MedicationManagementActivity.class);
    }

    public static void show(Context context, int id, String title, String text, Class<?> openScreen) {
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "복약 알림", NotificationManager.IMPORTANCE_HIGH);
            context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }

        Intent open = new Intent(context, openScreen);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(context, id, open,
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
        if (!isMedAlarmOn(context)) {
            cancel(context, planId, slotId);
            return;
        }
        int id = alarmId(planId, slotId);
        Intent intent = new Intent(context, MedicationAlarmReceiver.class);
        intent.putExtra("notificationId", id);
        intent.putExtra("drugName", drugName != null ? drugName : "약");
        intent.putExtra("detail", detail);
        PendingIntent pi = PendingIntent.getBroadcast(context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        setAlarm(context, pi, hhmm);
    }

    // 오늘 hhmm에 정확히 울리도록 예약 (정확한 알람 권한이 없으면 근사 시각)
    private static void setAlarm(Context context, PendingIntent pi, String hhmm) {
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

    // 식사 예정 시각에 "OO 드실 시간이에요" 알림 예약 (식사 계획마다 하나, 다시 예약하면 덮어씀)
    public static void scheduleMeal(Context context, String mealPlanId, String mealName, String hhmm) {
        if (!isMealAlarmOn(context)) {
            cancelMeal(context, mealPlanId);
            return;
        }
        int id = ("meal|" + mealPlanId).hashCode();
        Intent intent = new Intent(context, MedicationAlarmReceiver.class);
        intent.putExtra("type", "meal");
        intent.putExtra("notificationId", id);
        intent.putExtra("mealName", mealName);
        PendingIntent pi = PendingIntent.getBroadcast(context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        setAlarm(context, pi, hhmm);
    }

    public static void cancelMeal(Context context, String mealPlanId) {
        int id = ("meal|" + mealPlanId).hashCode();
        PendingIntent pi = PendingIntent.getBroadcast(context, id, new Intent(context, MedicationAlarmReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        ((AlarmManager) context.getSystemService(Context.ALARM_SERVICE)).cancel(pi);
    }

    // 식약처 제품명은 길어서 짧게: "다이아벡스정500밀리그램(메트포르민염산염)" → "다이아벡스정 500mg"
    public static String shortName(String name) {
        if (name == null) return "약";
        String n = name.replaceAll("\\(.*?\\)", "").replace("밀리그램", "mg").replace("마이크로그램", "μg").trim();
        return n.replaceAll("([가-힣])(\\d)", "$1 $2");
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
