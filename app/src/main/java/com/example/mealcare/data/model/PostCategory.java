package com.example.mealcare.data.model;

/** 커뮤니티 게시글 분류. Firestore에는 code, 화면에는 displayName을 사용합니다. */
public enum PostCategory {
    HEALTH_INFO("healthInfo", "건강 정보"),
    MEAL_STORY("mealStory", "식사 이야기"),
    MEDICATION_EXPERIENCE("medicationExperience", "복약 경험"),
    LIFE_TIP("lifeTip", "생활 팁"),
    FREE_TALK("freeTalk", "자유 이야기");

    private final String code;
    private final String displayName;

    PostCategory(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    public String getCode() { return code; }

    public String getDisplayName() { return displayName; }

    /** 조회한 Post.getCategory()의 코드에 해당하는 분류를 반환합니다. 알 수 없는 코드는 null입니다. */
    public static PostCategory fromCode(String code) {
        for (PostCategory category : values()) {
            if (category.code.equals(code)) return category;
        }
        return null;
    }
}
