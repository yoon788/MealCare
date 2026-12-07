package com.example.mealcare.data;

import com.example.mealcare.data.model.Comment;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.Source;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/** 게시글의 comments 하위 컬렉션에서 댓글을 등록·조회·수정·삭제합니다. */
public final class CommentRepository {
    private final FirebaseFirestore db;
    private final Supplier<String> currentUid;

    public CommentRepository() {
        this(FirebaseFirestore.getInstance(), CurrentUser::authenticatedUid);
    }

    CommentRepository(FirebaseFirestore db, Supplier<String> currentUid) {
        this.db = db;
        this.currentUid = currentUid;
    }

    /** 등록창과 수정창에서 전각 공백을 포함해 빈 본문을 같은 기준으로 확인합니다. */
    public static boolean isBlankBody(String body) {
        return PostRepository.isBlankText(body);
    }

    /**
     * 공개 게시글에 댓글 한 개를 등록하고 댓글 ID를 반환합니다. 게시글의 댓글 수도 함께 증가합니다.
     * <pre>{@code
     * Task<String> saved = new CommentRepository().createComment(post.getPostId(), body);
     * }</pre>
     */
    public Task<String> createComment(String postId, String body) {
        return createComment(UUID.randomUUID(), postId, body);
    }

    /** 같은 초안을 재전송할 때는 처음 사용한 submissionId를 그대로 넘깁니다. */
    public Task<String> createComment(UUID submissionId, String postId, String body) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        if (submissionId == null || isBlankBody(body)) {
            return Tasks.forException(new IllegalArgumentException("요청 ID와 댓글 본문이 필요합니다."));
        }
        final DocumentReference post;
        try {
            post = postRef(postId);
        } catch (IllegalArgumentException error) {
            return Tasks.forException(error);
        }
        String commentId = FirestoreIds.pair(uid, submissionId.toString());
        DocumentReference comment = post.collection("comments").document(commentId);
        Map<String, Object> fields = new HashMap<>();
        fields.put("commentId", commentId);
        fields.put("postId", post.getId());
        fields.put("authorUid", uid);
        fields.put("body", body.trim());
        fields.put("status", "published");

        return db.runTransaction(tx -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            DocumentSnapshot parent = tx.get(post);
            if (!parent.exists() || !"published".equals(parent.getString("status"))) {
                throw new FirebaseFirestoreException("댓글을 작성할 게시글이 없습니다.",
                        FirebaseFirestoreException.Code.NOT_FOUND);
            }
            DocumentSnapshot existing = tx.get(comment);
            if (existing.exists()) {
                PlanDocument.checkRetry(existing, fields, "다른 내용으로 이미 등록된 댓글입니다.");
            } else {
                // 규칙은 lastCommentId의 새 댓글과 +1을 짝지어 확인합니다. 글 수정 시각은 건드리지 않습니다.
                tx.set(comment, PlanDocument.withServerTimestamps(fields));
                tx.update(post, "commentCount", FieldValue.increment(1L), "lastCommentId", commentId);
            }
            return commentId;
        }).onSuccessTask(Runnable::run, id -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            return Tasks.forResult(id);
        });
    }

    /**
     * 내 댓글 본문을 수정합니다. 수정창을 열 때 읽은 updatedAt으로 다른 기기의 변경을 확인합니다.
     * <pre>{@code
     * comments.updateComment(comment.getPostId(), comment.getCommentId(), comment.getUpdatedAt(), newBody);
     * }</pre>
     */
    public Task<Void> updateComment(String postId, String commentId, Timestamp expectedUpdatedAt, String newBody) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        if (isBlankBody(newBody)) {
            return Tasks.forException(new IllegalArgumentException("댓글 본문이 필요합니다."));
        }
        String text = newBody.trim();
        final DocumentReference ref;
        try {
            ref = postRef(postId).collection("comments").document(PlanDocument.documentId(commentId, "댓글 ID"));
        } catch (IllegalArgumentException error) {
            return Tasks.forException(error);
        }
        return db.<Void>runTransaction(tx -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            DocumentSnapshot saved = tx.get(ref);
            requireOwnPublishedComment(saved, uid);
            // 이미 같은 본문으로 저장된 요청은 성공으로 처리하고 수정 시각을 유지합니다.
            if (text.equals(saved.getString("body"))) return null;
            if (!Objects.equals(expectedUpdatedAt, saved.getTimestamp("updatedAt"))) {
                throw new FirebaseFirestoreException("다른 곳에서 댓글을 수정했습니다.",
                        FirebaseFirestoreException.Code.FAILED_PRECONDITION);
            }
            tx.update(ref, "body", text, "updatedAt", FieldValue.serverTimestamp());
            return null;
        }).onSuccessTask(Runnable::run, unused -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            return Tasks.forResult(null);
        });
    }

    /**
     * 내 댓글을 삭제 상태로 바꾸고 게시글의 댓글 수를 1 줄입니다. 두 변경은 함께 저장됩니다.
     * <pre>{@code
     * Task<Void> deleted = new CommentRepository().deleteComment(comment.getPostId(), comment.getCommentId());
     * }</pre>
     */
    public Task<Void> deleteComment(String postId, String commentId) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        final DocumentReference post;
        final DocumentReference comment;
        try {
            post = postRef(postId);
            comment = post.collection("comments").document(PlanDocument.documentId(commentId, "댓글 ID"));
        } catch (IllegalArgumentException error) {
            return Tasks.forException(error);
        }
        return db.<Void>runTransaction(tx -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            DocumentSnapshot parent = tx.get(post);
            if (!parent.exists() || !"published".equals(parent.getString("status"))) {
                throw new FirebaseFirestoreException("게시글을 찾을 수 없습니다.",
                        FirebaseFirestoreException.Code.NOT_FOUND);
            }
            requireOwnPublishedComment(tx.get(comment), uid);
            Object count = parent.get("commentCount");
            if (!(count instanceof Long) || (long) count < 1) {
                throw new FirebaseFirestoreException("게시글의 댓글 수를 확인해 주세요.",
                        FirebaseFirestoreException.Code.FAILED_PRECONDITION);
            }
            // 두 기기에서 같은 댓글을 삭제해도 공개 상태에서 삭제 상태로 바뀔 때 한 번만 차감됩니다.
            tx.update(comment, "status", "deleted", "deletedAt", FieldValue.serverTimestamp());
            tx.update(post, "commentCount", FieldValue.increment(-1L), "lastCommentId", comment.getId());
            return null;
        }).onSuccessTask(Runnable::run, unused -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            return Tasks.forResult(null);
        });
    }

    private DocumentReference postRef(String postId) {
        return db.collection("posts").document(PlanDocument.documentId(postId, "게시글 ID"));
    }

    private static void requireOwnPublishedComment(DocumentSnapshot comment, String uid)
            throws FirebaseFirestoreException {
        if (!comment.exists() || !"published".equals(comment.getString("status"))) {
            throw new FirebaseFirestoreException("댓글을 찾을 수 없습니다.", FirebaseFirestoreException.Code.NOT_FOUND);
        }
        if (!uid.equals(comment.getString("authorUid"))) {
            throw new FirebaseFirestoreException("댓글 작성자만 변경할 수 있습니다.",
                    FirebaseFirestoreException.Code.PERMISSION_DENIED);
        }
    }

    /**
     * 선택한 공개 게시글의 공개 댓글을 오래된 순서로 반환합니다. 댓글이 없으면 빈 목록입니다.
     * <pre>{@code
     * Task<List<Comment>> comments = new CommentRepository().getComments(post.getPostId());
     * }</pre>
     */
    public Task<List<Comment>> getComments(String postId) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        final DocumentReference post;
        try {
            post = postRef(postId);
        } catch (IllegalArgumentException error) {
            return Tasks.forException(error);
        }
        return post.collection("comments").whereEqualTo("status", "published").get(Source.SERVER)
                .onSuccessTask(Runnable::run, snapshot -> {
                    CurrentUser.requireSameAccount(uid, currentUid);
                    List<Comment> comments = new ArrayList<>(snapshot.size());
                    for (QueryDocumentSnapshot doc : snapshot) {
                        Comment comment = doc.toObject(Comment.class);
                        comment.setCommentId(doc.getId());
                        comment.setPostId(post.getId());
                        comments.add(comment);
                    }
                    // 한 글의 댓글을 모두 받으므로 기기에서 정렬합니다. 같은 시각이면 문서 ID 순입니다.
                    comments.sort(Comparator.comparing(Comment::getCreatedAt,
                                    Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(Comment::getCommentId));
                    return Tasks.forResult(comments);
                });
    }
}
