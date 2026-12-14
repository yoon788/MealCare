package com.example.mealcare.data;

import com.example.mealcare.data.model.Post;
import com.example.mealcare.data.model.PostCategory;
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
import com.google.firebase.firestore.Transaction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/** 환자와 보호자가 공유하는 posts/{postId} 게시판입니다. */
public final class PostRepository {
    private final FirebaseFirestore db;
    private final Supplier<String> currentUid;

    public PostRepository() {
        this(FirebaseFirestore.getInstance(), CurrentUser::authenticatedUid);
    }

    PostRepository(FirebaseFirestore db, Supplier<String> currentUid) {
        this.db = db;
        this.currentUid = currentUid;
    }

    /** 제목·본문·댓글이 전각 공백, 줄바꿈 등 공백 문자로만 이루어졌는지 확인합니다. */
    public static boolean isBlankText(String text) {
        return text == null || text.trim().matches("[\\s\\p{Z}\\u0085]*");
    }

    /**
     * 로그인한 회원을 작성자로 저장하고 postId를 반환합니다. 등록 시각은 Firestore가 기록합니다.
     * <pre>{@code
     * Task<String> saved = new PostRepository().createPost(PostCategory.LIFE_TIP, title, body);
     * }</pre>
     */
    public Task<String> createPost(PostCategory category, String title, String body) {
        return createPost(UUID.randomUUID(), category, title, body);
    }

    /** 결과를 받지 못해 다시 제출할 때는 초안에서 보관한 동일한 submissionId를 넘깁니다. */
    public Task<String> createPost(UUID submissionId, PostCategory category, String title, String body) {
        if (submissionId == null || category == null || isBlankText(title) || isBlankText(body)) {
            return Tasks.forException(new IllegalArgumentException("요청 ID, 분류, 제목, 본문이 필요합니다."));
        }
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        DocumentReference ref = db.collection("posts").document(FirestoreIds.pair(uid, submissionId.toString()));
        Map<String, Object> fields = new HashMap<>();
        fields.put("postId", ref.getId());
        fields.put("authorUid", uid);
        fields.put("status", "published");
        fields.put("category", category.getCode());
        fields.put("title", title.trim());
        fields.put("body", body.trim());
        return db.runTransaction(tx -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            if (!"active".equals(tx.get(db.collection("users").document(uid)).getString("status"))) {
                throw new FirebaseFirestoreException("활성 회원만 게시글을 작성할 수 있습니다.",
                        FirebaseFirestoreException.Code.PERMISSION_DENIED);
            }
            DocumentSnapshot existing = tx.get(ref);
            if (existing.exists()) {
                PlanDocument.checkRetry(existing, fields, "이미 처리된 게시글 등록 요청입니다.");
            } else {
                Map<String, Object> post = PlanDocument.withServerTimestamps(fields);
                post.put("commentCount", 0);
                tx.set(ref, post);
            }
            return ref.getId();
        }).onSuccessTask(Runnable::run, id -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            return Tasks.forResult(id);
        });
    }

    /**
     * 공개 상태인 글을 서버에서 최신순으로 한 번 읽습니다. 게시글이 없으면 빈 목록입니다.
     * <pre>{@code
     * Task<List<Post>> posts = new PostRepository().getPosts();
     * }</pre>
     */
    public Task<List<Post>> getPosts() {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        return db.collection("posts").whereEqualTo("status", "published").get(Source.SERVER)
                .onSuccessTask(Runnable::run, snapshot -> {
                    CurrentUser.requireSameAccount(uid, currentUid);
                    List<Post> posts = new ArrayList<>(snapshot.size());
                    for (QueryDocumentSnapshot doc : snapshot) {
                        posts.add(fromDocument(doc));
                    }
                    // 공개 글을 모두 받으므로 복합 색인 없이 기기에서 최신순으로 정렬합니다.
                    posts.sort(Comparator.comparing(Post::getCreatedAt,
                                    Comparator.nullsLast(Comparator.reverseOrder()))
                            .thenComparing(Post::getPostId, Comparator.reverseOrder()));
                    return Tasks.forResult(posts);
                });
    }

    /**
     * 상세 화면을 열 때 선택한 공개 게시글 한 건을 서버에서 읽습니다.
     * <pre>{@code
     * Task<Post> detail = new PostRepository().getPost(selectedPost.getPostId());
     * }</pre>
     */
    public Task<Post> getPost(String postId) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        final DocumentReference ref;
        try {
            ref = db.collection("posts").document(PlanDocument.documentId(postId, "게시글 ID"));
        } catch (IllegalArgumentException error) {
            return Tasks.forException(error);
        }
        return ref.get(Source.SERVER).onSuccessTask(Runnable::run, doc -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            if (!doc.exists() || !"published".equals(doc.getString("status"))) {
                throw new FirebaseFirestoreException("조회할 수 있는 게시글이 없습니다.",
                        FirebaseFirestoreException.Code.NOT_FOUND);
            }
            return Tasks.forResult(fromDocument(doc));
        });
    }

    /**
     * 작성자가 공개 게시글의 분류·제목·본문을 수정합니다. 수정 화면을 열 때 읽은 시각을 넘깁니다.
     * <pre>{@code
     * posts.updatePost(post.getPostId(), post.getUpdatedAt(), PostCategory.LIFE_TIP, title, body);
     * }</pre>
     */
    public Task<Void> updatePost(String postId, Timestamp expectedUpdatedAt, PostCategory category,
                                 String title, String body) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        final DocumentReference ref;
        final String newTitle, newBody;
        try {
            ref = db.collection("posts").document(PlanDocument.documentId(postId, "게시글 ID"));
            if (category == null) throw new IllegalArgumentException("분류가 필요합니다.");
            if (isBlankText(title)) throw new IllegalArgumentException("제목 값이 필요합니다.");
            if (isBlankText(body)) throw new IllegalArgumentException("본문 값이 필요합니다.");
            newTitle = title.trim();
            newBody = body.trim();
        } catch (IllegalArgumentException error) {
            return Tasks.forException(error);
        }
        return db.<Void>runTransaction(tx -> {
            DocumentSnapshot post = requireOwnPublishedPost(tx, ref, uid);
            // 같은 내용을 다시 제출하면 최초 수정 시각을 유지합니다.
            if (newTitle.equals(post.getString("title")) && newBody.equals(post.getString("body"))
                    && category.getCode().equals(post.getString("category"))) return null;
            if (!Objects.equals(expectedUpdatedAt, post.getTimestamp("updatedAt"))) {
                throw new FirebaseFirestoreException("다른 곳에서 게시글을 수정했습니다.",
                        FirebaseFirestoreException.Code.FAILED_PRECONDITION);
            }
            tx.update(ref, "category", category.getCode(), "title", newTitle, "body", newBody,
                    "updatedAt", FieldValue.serverTimestamp());
            return null;
        }).onSuccessTask(Runnable::run, unused -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            return Tasks.forResult(null);
        });
    }

    /**
     * 내 게시글을 삭제 상태로 바꿉니다. 목록과 상세 조회에서 제외되며 내용 수정 시각은 유지합니다.
     * <pre>{@code
     * Task<Void> deleted = new PostRepository().deletePost(post.getPostId());
     * }</pre>
     */
    public Task<Void> deletePost(String postId) {
        String uid = currentUid.get();
        if (uid == null) return Tasks.forException(new IllegalStateException("로그인이 필요합니다."));
        final DocumentReference ref;
        try {
            ref = db.collection("posts").document(PlanDocument.documentId(postId, "게시글 ID"));
        } catch (IllegalArgumentException error) {
            return Tasks.forException(error);
        }
        return db.<Void>runTransaction(tx -> {
            requireOwnPublishedPost(tx, ref, uid);
            tx.update(ref, "status", "deleted", "deletedAt", FieldValue.serverTimestamp());
            return null;
        }).onSuccessTask(Runnable::run, unused -> {
            CurrentUser.requireSameAccount(uid, currentUid);
            return Tasks.forResult(null);
        });
    }

    private DocumentSnapshot requireOwnPublishedPost(Transaction tx, DocumentReference ref, String uid)
            throws FirebaseFirestoreException {
        CurrentUser.requireSameAccount(uid, currentUid);
        DocumentSnapshot post = tx.get(ref);
        if (!post.exists() || !"published".equals(post.getString("status"))) {
            throw new FirebaseFirestoreException("게시글을 찾을 수 없습니다.",
                    FirebaseFirestoreException.Code.NOT_FOUND);
        }
        if (!uid.equals(post.getString("authorUid"))) {
            throw new FirebaseFirestoreException("작성자만 이 게시글을 변경할 수 있습니다.",
                    FirebaseFirestoreException.Code.PERMISSION_DENIED);
        }
        return post;
    }

    private static Post fromDocument(DocumentSnapshot doc) {
        Post post = doc.toObject(Post.class);
        post.setPostId(doc.getId());
        return post;
    }
}
