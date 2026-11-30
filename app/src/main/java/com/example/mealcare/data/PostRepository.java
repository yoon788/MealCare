package com.example.mealcare.data;

import com.example.mealcare.data.model.Post;
import com.example.mealcare.data.model.PostCategory;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.Source;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
        if (submissionId == null || category == null || title == null || title.trim().isEmpty()
                || body == null || body.trim().isEmpty()) {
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
        return db.collection("posts").whereEqualTo("status", "published")
                .orderBy("createdAt", Query.Direction.DESCENDING).get(Source.SERVER)
                .onSuccessTask(Runnable::run, snapshot -> {
                    CurrentUser.requireSameAccount(uid, currentUid);
                    List<Post> posts = new ArrayList<>(snapshot.size());
                    for (QueryDocumentSnapshot doc : snapshot) {
                        Post post = doc.toObject(Post.class);
                        post.setPostId(doc.getId());
                        posts.add(post);
                    }
                    return Tasks.forResult(posts);
                });
    }
}
