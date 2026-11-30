package com.example.mealcare.data;

import com.example.mealcare.data.model.Invite;
import com.example.mealcare.data.model.Permission;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.SetOptions;
import com.google.firebase.firestore.Source;
import com.google.firebase.firestore.Transaction;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import static com.google.firebase.firestore.FirebaseFirestoreException.Code.ALREADY_EXISTS;
import static com.google.firebase.firestore.FirebaseFirestoreException.Code.FAILED_PRECONDITION;
import static com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND;
import static com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED;
import static com.google.firebase.firestore.FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED;

/** 환자가 초대를 발급하고 보호자가 확인·수락합니다. 모든 작업은 Firestore Android SDK를 사용합니다. */
public final class InviteRepository {
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int TEN_MINUTES = 600;
    private static final int MAX_ATTEMPTS = 5;
    private final SecureRandom random = new SecureRandom();
    private final FirebaseFirestore db;
    private final Supplier<String> currentUid;

    public InviteRepository() {
        this(FirebaseFirestore.getInstance(), CurrentUser::authenticatedUid);
    }

    InviteRepository(FirebaseFirestore db, Supplier<String> currentUid) {
        this.db = db;
        this.currentUid = currentUid;
    }

    /** code는 보호자에게 전달하고, inviteId는 취소할 때 사용합니다. */
    public static final class IssuedInvite {
        public final String code;
        public final String inviteId;
        public final long expiresAtMillis;

        private IssuedInvite(String code, String id, Timestamp expiresAt) {
            this.code = code;
            inviteId = id;
            expiresAtMillis = expiresAt.toDate().getTime();
        }
    }

    /** 예: {@code invites.createInvite(grants)}. 코드는 6자리이며 Firestore 시각 기준으로 10분간 유효합니다. */
    public Task<IssuedInvite> createInvite(Permission permissions) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        final Map<String, Boolean> grants;
        try {
            grants = CareLinkRepository.permissionFields(permissions);
        } catch (IllegalArgumentException error) {
            return Tasks.forException(error);
        }
        return touchClock(uid).onSuccessTask(Runnable::run, unused -> issue(uid, grants, 1));
    }

    // 기기 시계가 틀려도 만료와 시도 제한은 같은 서버 시각을 기준으로 계산합니다.
    private Task<Void> touchClock(String uid) {
        return db.collection("inviteAttempts").document(uid)
                .set(Collections.singletonMap("checkedAt", FieldValue.serverTimestamp()), SetOptions.merge());
    }

    private static Timestamp tenMinutesAfter(Timestamp time) {
        return new Timestamp(time.getSeconds() + TEN_MINUTES, time.getNanoseconds());
    }

    private Task<IssuedInvite> issue(String uid, Map<String, Boolean> grants, int attempt) {
        StringBuilder text = new StringBuilder(6);
        for (int i = 0; i < 6; i++) text.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        String code = text.toString();
        CollectionReference invites = db.collection("invites");
        DocumentReference invite = invites.document(FirestoreIds.hash(code));
        return db.runTransaction(tx -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            DocumentSnapshot account = tx.get(db.collection("users").document(uid));
            CurrentUser.requireRole(account, "patient");
            Timestamp issuedAt = tx.get(db.collection("inviteAttempts").document(uid)).getTimestamp("checkedAt");
            // 이전 버전이 코드 원문을 문서 ID로 쓴 경우에도 해당 코드를 재발급하지 않습니다.
            if (tx.get(invite).exists() || tx.get(invites.document(code)).exists()) return (IssuedInvite) null;
            Timestamp expiresAt = tenMinutesAfter(issuedAt);
            Map<String, Object> fields = new HashMap<>();
            fields.put("inviteId", invite.getId());
            fields.put("patientUid", uid);
            fields.put("permissions", grants);
            fields.put("status", "active");
            fields.put("createdAt", issuedAt);
            fields.put("expiresAt", expiresAt);
            // 이전 회원은 공개 프로필이 없어도 자기 이름으로 초대를 발급할 수 있습니다.
            String legacyName = account.getString("name");
            if (legacyName != null) fields.put("patientName", legacyName);
            tx.set(invite, fields);
            return new IssuedInvite(code, invite.getId(), expiresAt);
        }).continueWithTask(Runnable::run, task -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            if (task.isSuccessful() && task.getResult() != null) return Tasks.forResult(task.getResult());
            Exception error = task.getException();
            // 다른 환자의 기존 코드는 읽기 권한이 없어도 충돌로 처리합니다.
            if (error != null && (!(error instanceof FirebaseFirestoreException)
                    || ((FirebaseFirestoreException) error).getCode() != PERMISSION_DENIED)) return Tasks.forException(error);
            if (attempt < MAX_ATTEMPTS) return issue(uid, grants, attempt + 1);
            return Tasks.forException(error != null ? error :
                    new FirebaseFirestoreException("새 초대 코드를 다시 요청해 주세요.", RESOURCE_EXHAUSTED));
        });
    }

    /** 예: {@code invites.previewInvite(code)}. 환자 이름만 반환하며 초대를 사용 처리하지 않습니다. */
    public Task<String> previewInvite(String code) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        return requestedInvite(uid, code).onSuccessTask(Runnable::run, ref -> db.runTransaction(tx -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            DocumentSnapshot snapshot = tx.get(ref);
            Invite invite = readInvite(snapshot);
            requireActive(invite, tx.get(db.collection("inviteAttempts").document(uid)).getTimestamp("checkedAt"));
            String name = snapshot.getString("patientName");
            if (name == null) {
                name = tx.get(db.collection("publicProfiles").document(invite.getPatientUid())).getString("nickname");
            }
            if (name == null || name.trim().isEmpty()) {
                throw new FirebaseFirestoreException("환자의 공개 이름이 없습니다.", NOT_FOUND);
            }
            return name;
        })).onSuccessTask(Runnable::run, name -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            return Tasks.forResult(name);
        });
    }

    /** 예: {@code invites.acceptInvite(code)}. 사용 처리와 연결 저장이 모두 성공하면 연결 ID를 반환합니다. */
    public Task<String> acceptInvite(String code) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        return requestedInvite(uid, code).onSuccessTask(Runnable::run, ref -> ref.get(Source.SERVER))
                .onSuccessTask(Runnable::run, snapshot -> {
                    CurrentUser.requireSameAccount(uid, currentUid);
                    Invite invite = readInvite(snapshot);
                    String patient = invite.getPatientUid();
                    CollectionReference links = db.collection("careLinks");
                    // Android 트랜잭션은 문서만 읽으므로 과거 자동 ID를 먼저 찾고, 저장 직전에 다시 검사합니다.
                    return links.whereEqualTo("patientUid", patient).whereEqualTo("caregiverUid", uid)
                            .limit(2).get(Source.SERVER).onSuccessTask(Runnable::run, matches -> {
                                if (matches.size() > 1) throw new FirebaseFirestoreException("중복된 연결입니다.", FAILED_PRECONDITION);
                                DocumentReference link = matches.isEmpty() ? links.document(FirestoreIds.pair(patient, uid))
                                        : matches.getDocuments().get(0).getReference();
                                return db.runTransaction(tx -> accept(tx, uid, patient, snapshot.getReference(), link));
                            });
                }).onSuccessTask(Runnable::run, id -> {
                    CurrentUser.requireSameAccount(uid, currentUid);
                    return Tasks.forResult(id);
                });
    }

    private String accept(Transaction tx, String uid, String patient, DocumentReference ref, DocumentReference link)
            throws FirebaseFirestoreException {
        CurrentUser.requireSameAccount(uid, currentUid);
        CurrentUser.requireRole(tx.get(db.collection("users").document(uid)), "caregiver");
        Invite invite = readInvite(tx.get(ref));
        if (uid.equals(patient) || !patient.equals(invite.getPatientUid())) {
            throw new FirebaseFirestoreException("환자 정보를 확인해 주세요.", PERMISSION_DENIED);
        }
        DocumentSnapshot before = tx.get(link);
        if (before.exists() && (!patient.equals(before.getString("patientUid")) || !uid.equals(before.getString("caregiverUid")))) {
            throw new FirebaseFirestoreException("다른 회원의 연결입니다.", PERMISSION_DENIED);
        }
        if ("used".equals(invite.getStatus()) && uid.equals(invite.getUsedByUid()) && "active".equals(before.getString("status"))) {
            return link.getId();
        }
        requireActive(invite, tx.get(db.collection("inviteAttempts").document(uid)).getTimestamp("checkedAt"));
        FieldValue now = FieldValue.serverTimestamp();
        Map<String, Object> fields = new HashMap<>();
        fields.put("linkId", link.getId());
        fields.put("patientUid", patient);
        fields.put("caregiverUid", uid);
        fields.put("inviteId", ref.getId());
        fields.put("permissions", CareLinkRepository.permissionFields(invite.getPermissions()));
        fields.put("status", "active");
        fields.put("updatedAt", now);
        if (!before.exists()) {
            fields.put("createdAt", now);
            tx.set(link, fields);
        } else {
            if ("active".equals(before.getString("status"))) throw new FirebaseFirestoreException("이미 연결된 회원입니다.", ALREADY_EXISTS);
            if (!"revoked".equals(before.getString("status"))) throw new FirebaseFirestoreException("연결 상태를 확인해 주세요.", FAILED_PRECONDITION);
            tx.set(link.collection("history").document(ref.getId()), before.getData());
            fields.put("historyId", ref.getId());
            fields.put("revokedAt", FieldValue.delete());
            fields.put("revokedByUid", FieldValue.delete());
            tx.update(link, fields);
        }
        tx.update(ref, "status", "used", "usedAt", now, "usedByUid", uid, "linkId", link.getId());
        return link.getId();
    }

    /** 실패한 입력도 횟수에 포함되도록 초대를 읽기 전에 시도 횟수를 별도 트랜잭션으로 저장합니다. */
    private Task<DocumentReference> requestedInvite(String uid, String code) {
        String text = code == null || code.length() > 64 ? "" : code.trim().toUpperCase(Locale.ROOT);
        String legacy = text.replaceAll("[-\\s]", "");
        // 일반 코드는 그대로, 이전 24자리 코드는 구분자를 제거한 뒤 조회합니다.
        String id;
        if (text.matches("[A-HJ-NP-Z2-9]{6}")) id = FirestoreIds.hash(text);
        else if (legacy.matches("[A-F0-9]{24}")) id = FirestoreIds.hash(legacy);
        else id = "invalid";
        DocumentReference counter = db.collection("inviteAttempts").document(uid);
        return touchClock(uid).onSuccessTask(Runnable::run, unused -> db.runTransaction(tx -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            CurrentUser.requireRole(tx.get(db.collection("users").document(uid)), "caregiver");
            DocumentSnapshot previous = tx.get(counter);
            Timestamp now = previous.getTimestamp("checkedAt");
            Timestamp resetAt = previous.getTimestamp("resetAt");
            boolean inWindow = resetAt != null && resetAt.compareTo(now) > 0;
            long count = inWindow ? previous.getLong("count") : 0;
            if (count >= MAX_ATTEMPTS) throw new FirebaseFirestoreException("10분 후 다시 시도해 주세요.", RESOURCE_EXHAUSTED);
            tx.update(counter, "count", count + 1, "resetAt", inWindow ? resetAt : tenMinutesAfter(now), "inviteId", id);
            return id;
        })).onSuccessTask(Runnable::run, result -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            if ("invalid".equals(result)) throw new IllegalArgumentException("초대 코드 형식을 확인해 주세요.");
            return Tasks.forResult(db.collection("invites").document(result));
        });
    }

    private static Invite readInvite(DocumentSnapshot snapshot) throws FirebaseFirestoreException {
        if (!snapshot.exists()) throw new FirebaseFirestoreException("초대 코드를 찾을 수 없습니다.", NOT_FOUND);
        return snapshot.toObject(Invite.class);
    }

    private static void requireActive(Invite invite, Timestamp now) throws FirebaseFirestoreException {
        if (!"active".equals(invite.getStatus()) || invite.getExpiresAt() == null || invite.getExpiresAt().compareTo(now) <= 0) {
            throw new FirebaseFirestoreException("사용했거나 만료된 초대입니다.", FAILED_PRECONDITION);
        }
    }

    /** 예: {@code invites.revokeInvite(issued.inviteId)}. 발급자가 미사용 초대를 취소합니다. */
    public Task<Void> revokeInvite(String inviteId) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        if (inviteId == null || !inviteId.matches("[a-f0-9]{64}")) return Tasks.forException(new IllegalArgumentException("초대 ID가 올바르지 않습니다."));
        DocumentReference ref = db.collection("invites").document(inviteId);
        return db.<Void>runTransaction(tx -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            CurrentUser.requireRole(tx.get(db.collection("users").document(uid)), "patient");
            Invite invite = readInvite(tx.get(ref));
            if (!uid.equals(invite.getPatientUid())) throw new FirebaseFirestoreException("발급한 초대를 찾을 수 없습니다.", NOT_FOUND);
            if ("revoked".equals(invite.getStatus())) return null;
            if (!"active".equals(invite.getStatus())) throw new FirebaseFirestoreException("이미 사용한 초대입니다.", FAILED_PRECONDITION);
            tx.update(ref, "status", "revoked", "revokedAt", FieldValue.serverTimestamp());
            return null;
        }).onSuccessTask(Runnable::run, unused -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            return Tasks.forResult(null);
        });
    }
}
