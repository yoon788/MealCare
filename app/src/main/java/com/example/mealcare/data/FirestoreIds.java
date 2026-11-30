package com.example.mealcare.data;

import org.json.JSONArray;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 기존 초대, 환자·보호자 연결, 게시글과 같은 문서 ID를 계산합니다. */
final class FirestoreIds {
    private FirestoreIds() {}

    static String pair(String first, String second) {
        // 기존 두 값의 JSON 배열 표현에서는 슬래시를 이스케이프하지 않습니다.
        return hash(new JSONArray().put(first).put(second).toString().replace("\\/", "/"));
    }

    static String hash(String text) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                hex.append(Character.forDigit((value & 0xff) >>> 4, 16));
                hex.append(Character.forDigit(value & 15, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
