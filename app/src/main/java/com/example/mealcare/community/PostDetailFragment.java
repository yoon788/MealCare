package com.example.mealcare.community;

import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.example.mealcare.R;
import com.example.mealcare.data.CommentRepository;
import com.example.mealcare.data.PostRepository;
import com.example.mealcare.data.model.Comment;
import com.example.mealcare.data.model.Post;
import com.example.mealcare.data.model.PostCategory;
import com.example.mealcare.data.model.User;
import com.example.mealcare.databinding.ItemPostCommentBinding;
import com.example.mealcare.databinding.Screen16PostDetailsBinding;
import com.google.android.gms.tasks.Task;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.storage.FirebaseStorage;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public class PostDetailFragment extends Fragment {
    static final String ARG_POST_ID = "postId";
    private final PostRepository posts = new PostRepository();
    private final CommentRepository commentRepository = new CommentRepository();
    private Task<List<Comment>> commentRequest;
    private Task<User> authorProfileRequest;
    private CommentDraft commentDraft;
    private final OnBackPressedCallback waitForComment = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            Toast.makeText(requireContext(), R.string.comment_submitting, Toast.LENGTH_SHORT).show();
        }
    };
    private final OnBackPressedCallback waitForDelete = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            Toast.makeText(requireContext(), R.string.post_deleting, Toast.LENGTH_SHORT).show();
        }
    };

    public PostDetailFragment() {
        super(R.layout.screen_16_post_details);
    }

    // 상세 화면이 복원될 때도 같은 글을 찾을 수 있도록 ID만 전달합니다.
    static PostDetailFragment forPost(String postId) {
        Bundle args = new Bundle();
        args.putString(ARG_POST_ID, postId);
        PostDetailFragment fragment = new PostDetailFragment();
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Screen16PostDetailsBinding binding = Screen16PostDetailsBinding.bind(view);
        binding.buttonBack.setOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());
        Bundle args = getArguments();
        String postId = args == null ? null : args.getString(ARG_POST_ID);
        binding.commentSubmit.setOnClickListener(v -> {
            String body = binding.commentInput.getText().toString().trim();
            if (CommentRepository.isBlankBody(body)) {
                binding.commentInput.setError(getString(R.string.comment_input_hint));
                binding.commentInput.requestFocus();
                return;
            }
            // 디버그 예시 카드에는 실제 게시글 ID가 없습니다.
            if (postId == null) {
                Toast.makeText(requireContext(), R.string.community_view_only, Toast.LENGTH_SHORT).show();
                return;
            }
            if (commentDraft.pending != null || waitForDelete.isEnabled()) return;
            commentDraft.pending = commentRepository.createComment(commentDraft.idFor(body), postId, body);
            observeCommentSave(binding, postId);
        });
        showContent(binding);
    }

    @Override
    public void onDestroyView() {
        commentRequest = null;
        authorProfileRequest = null;
        Glide.with(this).clear(Screen16PostDetailsBinding.bind(requireView()).postAuthorPhoto);
        super.onDestroyView();
    }

    void showContent(Screen16PostDetailsBinding binding) {
        String postId = requireArguments().getString(ARG_POST_ID);
        DeleteRequest request = new ViewModelProvider(this).get(DeleteRequest.class);
        commentDraft = new ViewModelProvider(this).get(CommentDraft.class);
        binding.commentComposeLabel.setText(R.string.comment_compose);
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), waitForComment);
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), waitForDelete);
        getChildFragmentManager().setFragmentResultListener(CommunityActionDialog.CONFIRM_POST_DELETE,
                getViewLifecycleOwner(), (key, result) -> {
                    if (request.pending != null || commentDraft.pending != null
                            || !postId.equals(result.getString(ARG_POST_ID))) return;
                    request.pending = posts.deletePost(postId);
                    observeDelete(binding, postId, request);
                });
        getChildFragmentManager().setFragmentResultListener(CommunityActionDialog.COMMENT_CHANGED,
                getViewLifecycleOwner(), (key, result) -> {
                    if (!postId.equals(result.getString(ARG_POST_ID)) || waitForDelete.isEnabled()) return;
                    CommunityMainActivity host = (CommunityMainActivity) requireActivity();
                    if (result.getBoolean(CommunityActionDialog.RECHECK_POST)) {
                        // 댓글 삭제 후 목록 카드와 상세 화면 모두 서버의 댓글 수를 다시 표시합니다.
                        host.refreshPosts();
                        loadPost(binding, postId);
                    } else {
                        loadComments(binding, postId, host);
                    }
                });
        // 상세를 처음 열거나 앱으로 돌아올 때, 목록을 본 뒤 바뀐 제목·본문도 다시 읽습니다.
        getViewLifecycleOwner().getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override
            public void onStart(@NonNull LifecycleOwner owner) {
                if (request.pending != null) {
                    observeDelete(binding, postId, request);
                    return;
                }
                loadPost(binding, postId);
                if (commentDraft.pending != null) observeCommentSave(binding, postId);
            }
        });
    }

    private void loadPost(Screen16PostDetailsBinding binding, String postId) {
        CommunityMainActivity host = (CommunityMainActivity) requireActivity();
        commentRequest = null;
        authorProfileRequest = null;
        binding.postMenu.setVisibility(View.GONE);
        binding.detailContent.setVisibility(View.GONE);
        binding.heading.setText(R.string.post_detail_loading);

        posts.getPost(postId).addOnCompleteListener(host, task -> {
            // 조회 도중 닫혔거나 삭제 중인 상세 화면을 이전 응답으로 다시 열지 않습니다.
            if (getView() != binding.getRoot() || waitForDelete.isEnabled()) return;
            if (task.isSuccessful()) {
                bindPost(binding, task.getResult(), host);
                loadComments(binding, postId, host);
                binding.detailContent.setVisibility(View.VISIBLE);
                binding.heading.setText(R.string.post_detail_heading);
                return;
            }

            int message = R.string.community_posts_load_failed;
            Exception error = task.getException();
            if (error instanceof FirebaseFirestoreException) {
                FirebaseFirestoreException.Code code = ((FirebaseFirestoreException) error).getCode();
                // 삭제 문서는 보안 규칙에 따라 읽기 권한이 거부될 수도 있습니다.
                if (code == FirebaseFirestoreException.Code.NOT_FOUND
                        || code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    message = R.string.post_detail_unavailable;
                }
            }
            binding.heading.setText(message);
        });
    }

    private void observeDelete(Screen16PostDetailsBinding binding, String postId, DeleteRequest request) {
        CommunityMainActivity host = (CommunityMainActivity) requireActivity();
        waitForDelete.setEnabled(true);
        host.setNavigationEnabled(false);
        binding.postMenu.setVisibility(View.GONE);
        binding.detailContent.setVisibility(View.GONE);
        binding.heading.setText(R.string.post_deleting);
        request.pending.addOnCompleteListener(host, task -> {
            if (getView() != binding.getRoot() || request.pending != task
                    || getParentFragmentManager().isStateSaved()) return;
            request.pending = null;
            host.setNavigationEnabled(true);
            if (task.isSuccessful()) {
                host.removeDeletedPost(postId);
                getParentFragmentManager().popBackStack();
            } else {
                // 다른 기기에서 이미 삭제했을 수도 있으므로 목록과 상세를 서버에서 다시 읽습니다.
                waitForDelete.setEnabled(false);
                Toast.makeText(host, R.string.post_delete_failed, Toast.LENGTH_LONG).show();
                host.refreshPosts();
                loadPost(binding, postId);
            }
        });
    }

    /** 회전 후에도 진행 중인 삭제 요청의 결과를 받습니다. */
    public static class DeleteRequest extends ViewModel {
        private Task<Void> pending;
    }

    /** 화면 회전 중에는 같은 Task를, 앱 복원 후 같은 초안을 다시 제출할 때는 같은 요청 ID를 씁니다. */
    public static class CommentDraft extends ViewModel {
        private final SavedStateHandle state;
        private Task<String> pending;

        public CommentDraft(SavedStateHandle state) {
            this.state = state;
        }

        private UUID idFor(String body) {
            UUID draftId = state.get("commentDraftId");
            if (draftId == null) {
                draftId = UUID.randomUUID();
                state.set("commentDraftId", draftId);
            }
            // 같은 초안과 본문은 같은 요청입니다. 성공 후 새로 작성한 동일 문구는 별개 댓글입니다.
            return UUID.nameUUIDFromBytes((draftId + "\n" + body).getBytes(StandardCharsets.UTF_8));
        }

        private void clearSubmittedDraft() {
            state.remove("commentDraftId");
        }
    }

    private void observeCommentSave(Screen16PostDetailsBinding binding, String postId) {
        CommunityMainActivity host = (CommunityMainActivity) requireActivity();
        setCommentSending(binding, true);
        commentDraft.pending.addOnCompleteListener(host, task -> {
            if (getView() != binding.getRoot() || commentDraft.pending != task
                    || getParentFragmentManager().isStateSaved()) return;
            commentDraft.pending = null;
            setCommentSending(binding, false);
            if (!task.isSuccessful()) {
                int message = R.string.comment_submit_failed;
                if (task.getException() instanceof FirebaseFirestoreException) {
                    FirebaseFirestoreException.Code code = ((FirebaseFirestoreException) task.getException()).getCode();
                    if (code == FirebaseFirestoreException.Code.NOT_FOUND
                            || code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        message = R.string.comment_submit_unavailable;
                        host.refreshPosts();
                        loadPost(binding, postId);
                    }
                }
                Toast.makeText(host, message, Toast.LENGTH_LONG).show();
                return;
            }
            // 서버가 두 쓰기를 모두 확인한 뒤에만 입력란을 비우고 상세와 목록의 댓글 수를 갱신합니다.
            commentDraft.clearSubmittedDraft();
            binding.commentInput.setText("");
            host.refreshPosts();
            if (binding.detailContent.getVisibility() == View.VISIBLE) loadComments(binding, postId, host);
        });
    }

    private void setCommentSending(Screen16PostDetailsBinding binding, boolean sending) {
        waitForComment.setEnabled(sending);
        ((CommunityMainActivity) requireActivity()).setNavigationEnabled(!sending);
        binding.commentInput.setEnabled(!sending);
        binding.commentSubmit.setEnabled(!sending);
        binding.commentSubmit.setText(sending ? R.string.comment_submitting : R.string.comment_submit);
        binding.postMenu.setEnabled(!sending);
    }

    private void bindPost(Screen16PostDetailsBinding binding, Post post, CommunityMainActivity host) {
        PostCategory category = PostCategory.fromCode(post.getCategory());
        binding.postCategory.setText(category == null ? post.getCategory() : category.getDisplayName());
        binding.postTitle.setText(post.getTitle());
        binding.postBody.setText(post.getBody());
        binding.postCommentCount.setText(getString(R.string.post_comment_count, post.getCommentCount()));
        String uid = FirebaseAuth.getInstance().getUid();
        if (uid != null && uid.equals(post.getAuthorUid())) {
            showPostMenu(binding, post.getPostId());
        }
        binding.postTime.setText(post.getCreatedAt() == null ? "" :
                DateFormat.format("yyyy.MM.dd · HH:mm", post.getCreatedAt().toDate()));
        bindAuthor(binding, post.getAuthorUid(), host);
    }

    private void bindAuthor(Screen16PostDetailsBinding binding, String authorUid, CommunityMainActivity host) {
        binding.postAuthor.setText(R.string.community_author);
        Glide.with(this).clear(binding.postAuthorPhoto);
        binding.postAuthorPhoto.setImageResource(R.drawable.mc_ic_user);
        String viewer = FirebaseAuth.getInstance().getUid();
        authorProfileRequest = host.getPublicProfile(authorUid);
        authorProfileRequest.addOnCompleteListener(host, task -> {
            // 화면이나 계정이 바뀐 뒤 도착한 프로필로 현재 작성자를 덮어쓰지 않습니다.
            if (task != authorProfileRequest || getView() != binding.getRoot()
                    || !Objects.equals(viewer, FirebaseAuth.getInstance().getUid()) || !task.isSuccessful()) return;
            User author = task.getResult();
            binding.postAuthor.setText(author.getNickname());
            Object photo = authorPhotoModel(author.getProfileImagePath());
            if (photo == null) return;
            // 같은 경로의 사진 교체나 접근 권한 변경도 다음 조회에 반영합니다.
            Glide.with(this).load(photo)
                    .diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true)
                    .placeholder(R.drawable.mc_ic_user).error(R.drawable.mc_ic_user)
                    .centerCrop().into(binding.postAuthorPhoto);
        });
    }

    /** Storage 객체 경로와 gs:// 주소는 로그인 권한으로 읽고, 공개 HTTPS 사진도 지원합니다. */
    @Nullable
    private static Object authorPhotoModel(@Nullable String path) {
        if (path == null || path.isEmpty()) return null;
        Uri uri = Uri.parse(path);
        String scheme = uri.getScheme();
        try {
            if (scheme == null) return FirebaseStorage.getInstance().getReference().child(path);
            if ("gs".equalsIgnoreCase(scheme)) return FirebaseStorage.getInstance().getReferenceFromUrl(path);
            if ("https".equalsIgnoreCase(scheme) && uri.getHost() != null) {
                if ("firebasestorage.googleapis.com".equalsIgnoreCase(uri.getHost())
                        && uri.getQueryParameter("token") == null) {
                    return FirebaseStorage.getInstance().getReferenceFromUrl(path);
                }
                return uri;
            }
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            // 잘못된 버킷이나 경로가 들어 있는 기존 프로필도 기본 아이콘으로 표시합니다.
        }
        return null;
    }

    private void loadComments(Screen16PostDetailsBinding binding, String postId, CommunityMainActivity host) {
        binding.commentList.removeAllViews();
        binding.commentEmpty.setVisibility(View.VISIBLE);
        binding.commentEmpty.setText(R.string.comment_loading);

        // 게시글에 저장된 댓글 수가 0이어도 하위 컬렉션에서 실제 목록을 확인합니다.
        commentRequest = commentRepository.getComments(postId);
        commentRequest.addOnCompleteListener(host, task -> {
            if (getView() != binding.getRoot() || task != commentRequest || waitForDelete.isEnabled()) return;
            commentRequest = null;
            if (!task.isSuccessful()) {
                binding.commentEmpty.setText(R.string.comment_load_failed);
                return;
            }
            List<Comment> comments = task.getResult();
            binding.postCommentCount.setText(getString(R.string.post_comment_count, comments.size()));
            binding.commentEmpty.setText(R.string.comment_empty);
            binding.commentEmpty.setVisibility(comments.isEmpty() ? View.VISIBLE : View.GONE);
            for (Comment comment : comments) {
                addCommentRow(binding, comment, host);
            }
        });
    }

    private void addCommentRow(Screen16PostDetailsBinding binding, Comment comment, CommunityMainActivity host) {
        ItemPostCommentBinding row = ItemPostCommentBinding.inflate(getLayoutInflater(), binding.commentList, true);
        row.commentBody.setText(comment.getBody());
        row.commentTime.setText(comment.getCreatedAt() == null ? "" :
                DateFormat.format("yyyy.MM.dd · HH:mm", comment.getCreatedAt().toDate()));
        // 공개 닉네임이 없거나 조회 권한이 없으면 기본 표시인 '작성자'를 유지합니다.
        row.commentAuthor.setText(R.string.community_author);
        String authorUid = comment.getAuthorUid();
        if (authorUid == null || authorUid.isEmpty()) return;
        // 수정창에는 이 행을 읽었을 때의 댓글 ID·본문·수정 시각을 넘깁니다.
        if (authorUid.equals(FirebaseAuth.getInstance().getUid())) {
            row.commentMenu.setVisibility(View.VISIBLE);
            row.commentMenu.setOnClickListener(v -> openMenu(v, () ->
                    CommunityActionDialog.editComment(comment).show(getChildFragmentManager(), "editComment"),
                    CommunityActionDialog.confirmCommentDelete(comment)));
        }
        host.getNickname(authorUid).addOnSuccessListener(host, nickname -> {
            if (getView() == binding.getRoot() && row.getRoot().getParent() == binding.commentList) {
                row.commentAuthor.setText(nickname);
            }
        });
    }

    void showPostMenu(Screen16PostDetailsBinding binding, @Nullable String postId) {
        binding.postMenu.setVisibility(View.VISIBLE);
        binding.postMenu.setOnClickListener(v -> openMenu(v, () -> {
            Bundle args = new Bundle();
            args.putString(ARG_POST_ID, postId);
            getParentFragmentManager().beginTransaction()
                    .setReorderingAllowed(true)
                    .replace(R.id.tabContent, PostEditFragment.class, args)
                    .addToBackStack(null)
                    .commit();
        }, CommunityActionDialog.confirmPostDelete(postId)));
    }

    // 같은 메뉴를 쓰되 글은 수정 화면으로, 댓글은 수정 대화상자로 이동합니다.
    void openMenu(View anchor, Runnable edit, CommunityActionDialog deleteDialog) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.inflate(R.menu.community_edit_delete);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.actionEdit) {
                edit.run();
            } else if (item.getItemId() == R.id.actionDelete) {
                deleteDialog.show(getChildFragmentManager(), "delete");
            } else {
                return false;
            }
            return true;
        });
        menu.show();
    }
}
