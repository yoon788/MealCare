package com.example.mealcare;

import com.example.mealcare.data.local.DailyMedicationDose;
import com.example.mealcare.data.model.DoseSlot;
import com.example.mealcare.data.model.MedicationPlans;
import com.example.mealcare.data.model.MedicationRecord;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
public class TodayDose {
    public String planId;
    public String slotId;
    public String drugName;
    public String time;
    public int order;
    public MedicationRecord record;

    public static List<TodayDose> build(List<MedicationPlans> plans, List<MedicationRecord> records, String today) {
        Map<String, MedicationRecord> recordMap = new HashMap<>();
        for (MedicationRecord r : records) {
            recordMap.put(r.getPlanId() + "|" + r.getSlotId(), r);
        }
        int dow = DailyMedicationDose.weekdayOf(today);
        List<TodayDose> list = new ArrayList<>();

        for (MedicationPlans p : plans) {
            if (!"active".equals(p.getStatus())) continue;
            if (p.getStartDate() == null || p.getStartDate().compareTo(today) > 0) continue;
            if (p.getEndDate() != null && p.getEndDate().compareTo(today) < 0) continue;
            if (p.getDoseSlots() == null) continue;

            for (DoseSlot s : p.getDoseSlots()) {
                if (s.getDaysOfWeek() == null || !s.getDaysOfWeek().contains(dow)) continue;
                TodayDose d = new TodayDose();
                d.planId = p.getPlanId();
                d.slotId = s.getSlotId();
                d.drugName = p.getDrugName() != null ? p.getDrugName() : "약 이름 없음";
                d.time = timeText(s);
                d.order = orderOf(s);
                d.record = recordMap.get(d.planId + "|" + d.slotId);
                list.add(d);
            }
        }
        Collections.sort(list, (a, b) -> Integer.compare(a.order, b.order));
        return list;
    }

        private static String timeText(DoseSlot s) {
            if("fixed".equals(s.getTimingType())) return s.getLocalTime();

            int offset = s.getOffsetMinutes() != null ? s.getOffsetMinutes() : 0;
            String meal = mealName(s.getMealPlanId());
            if (offset < 0) return meal + " 식전 " + (-offset) + "분";
            if (offset == 0) return meal + " 식사 때";
            return meal + " 식후 " + offset + "분";
        }

        private static int orderOf(DoseSlot s) {
            if ("fixed".equals(s.getTimingType()) && s.getLocalTime() != null) {
                String[] t = s.getLocalTime().split(":");
                return Integer.parseInt(t[0]) * 60 + Integer.parseInt(t[1]);
            }
            int offset = s.getOffsetMinutes() != null ? s.getOffsetMinutes() : 0;
            if("breakfast".equals(s.getMealPlanId())) return 480 + offset;
            if("lunch".equals(s.getMealPlanId())) return 720 + offset;
            if("dinner".equals(s.getMealPlanId())) return 1110 + offset;
            return 1440;
        }

        public static String mealName(String type) {
            if("breakfast".equals(type)) return "아침";
            if("lunch".equals(type)) return "점심";
            if("dinner".equals(type)) return "저녁";
            return "식사";
        }
}
