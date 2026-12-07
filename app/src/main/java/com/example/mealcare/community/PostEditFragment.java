package com.example.mealcare.community;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.example.mealcare.R;
import com.example.mealcare.data.PostRepository;
import com.example.mealcare.data.model.Post;
import com.example.mealcare.data.model.PostCategory;
import com.example.mealcare.databinding.Screen15PostCreateBinding;
import com.google.android.gms.tasks.Task;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestoreException;

/** 작성 화면과 같은 양식을 사용해 내 게시글의 분류·제목·본문을 수정합니다. */
public class PostEditFragment extends Fragment {
    private final PostRepository posts = new PostRepository();
    private EditDraft draft;
    private String postId;

    private final OnBackPressedCallback waitForSave = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            Toast.makeText(requireContext(), R.string.post_edit_saving, Toast.LENGTH_SHORT).show();
        }
    };

    public PostEditFragment() {
        super(R.layout.screen_15_post_create);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Screen15PostCreateBinding binding = Screen15PostCreateBinding.bind(view);
        draft = new ViewModelProvider(this).get(EditDraft.class);
        postId = requireArguments().getString(PostDetailFragment.ARG_POST_ID);
        binding.editorHeading.setText(R.string.post_edit_heading);
        binding.buttonSubmit.setText(R.string.community_edit_done);
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), waitForSave);
        binding.buttonBack.setOnClickListener(v -> requireActivity().getOnBackPressedDispatcher().onBackPressed());
        binding.buttonSubmit.setOnClickListener(v -> submit(binding));

        if (postId == null) {
            binding.authorAccount.setText(R.string.community_view_only);
            binding.authorNickname.setText(R.string.post_preview_author);
            fillForm(binding, PostPreviewFragment.CATEGORY, getString(R.string.post_preview_title),
                    getString(R.string.post_preview_body), null);
        } else {
            binding.authorAccount.setVisibility(View.GONE);
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        Screen15PostCreateBinding binding = Screen15PostCreateBinding.bind(requireView());
        if (draft.pending != null) {
            observeSave(binding);
            return;
        }
        binding.editorStatus.setText(R.string.post_edit_status);
        if (postId == null) return;

        CommunityMainActivity host = (CommunityMainActivity) requireActivity();
        setEditable(binding, false);
        binding.editorStatus.setText(R.string.post_detail_loading);
        posts.getPost(postId).addOnCompleteListener(host, task -> {
            if (getView() != binding.getRoot()) return;
            if (!task.isSuccessful()) {
                binding.editorStatus.setText(R.string.community_posts_load_failed);
                return;
            }
            Post post = task.getResult();
            String uid = FirebaseAuth.getInstance().getUid();
            if (uid == null || !uid.equals(post.getAuthorUid())) {
                binding.editorStatus.setText(R.string.post_edit_author_only);
                return;
            }
            fillForm(binding, PostCategory.fromCode(post.getCategory()), post.getTitle(),
                    post.getBody(), post.getUpdatedAt());
            binding.editorStatus.setText(R.string.post_edit_status);
            setEditable(binding, true);
            host.getNickname(uid).addOnSuccessListener(host, name -> {
                if (getView() == binding.getRoot()) binding.authorNickname.setText(name);
            });
        });
    }

    private void fillForm(Screen15PostCreateBinding binding, PostCategory category,
                          String title, String body, @Nullable Timestamp version) {
        // 입력값은 Android가 복원합니다. 처음 열었을 때의 내용과 수정 시각만 한 번 채웁니다.
        if (draft.state.contains(EditDraft.VERSION)) return;
        binding.titleInput.setText(title);
        binding.bodyInput.setText(body);
        for (int i = 0; category != null && i < binding.categorySpinner.getCount(); i++) {
            if (category.getDisplayName().equals(binding.categorySpinner.getItemAtPosition(i))) {
                binding.categorySpinner.setSelection(i);
                break;
            }
        }
        draft.state.set(EditDraft.VERSION, version);
    }

    private void submit(Screen15PostCreateBinding binding) {
        if (draft.pending != null) return;
        PostCategory selected = null;
        for (PostCategory category : PostCategory.values()) {
            if (category.getDisplayName().equals(binding.categorySpinner.getSelectedItem())) {
                selected = category;
                break;
            }
        }
        if (selected == null) {
            Toast.makeText(requireContext(), R.string.post_select_category, Toast.LENGTH_SHORT).show();
            return;
        }
        String title = binding.titleInput.getText().toString().trim();
        String body = binding.bodyInput.getText().toString().trim();
        if (PostRepository.isBlankText(title)) {
            binding.titleInput.setError(getString(R.string.post_enter_title));
            binding.titleInput.requestFocus();
            return;
        }
        if (PostRepository.isBlankText(body)) {
            binding.bodyInput.setError(getString(R.string.post_enter_body));
            binding.bodyInput.requestFocus();
            return;
        }
        // 디버그용 예시 카드는 문서 ID가 없으므로 실제 게시글에 쓰지 않습니다.
        if (postId == null) {
            Toast.makeText(requireContext(), R.string.community_view_only, Toast.LENGTH_SHORT).show();
            getParentFragmentManager().popBackStack();
            return;
        }
        draft.pending = posts.updatePost(postId, draft.state.get(EditDraft.VERSION), selected, title, body);
        observeSave(binding);
    }

    private void observeSave(Screen15PostCreateBinding binding) {
        CommunityMainActivity host = (CommunityMainActivity) requireActivity();
        setEditable(binding, false);
        waitForSave.setEnabled(true);
        host.setNavigationEnabled(false);
        binding.editorStatus.setText(R.string.post_edit_saving);
        draft.pending.addOnCompleteListener(host, task -> {
            if (getView() != binding.getRoot() || draft.pending != task
                    || getParentFragmentManager().isStateSaved()) return;
            draft.pending = null;
            waitForSave.setEnabled(false);
            host.setNavigationEnabled(true);
            if (task.isSuccessful()) {
                host.refreshPosts();
                getParentFragmentManager().popBackStack();
                return;
            }
            setEditable(binding, true);
            int message = R.string.post_edit_failed;
            if (task.getException() instanceof FirebaseFirestoreException) {
                FirebaseFirestoreException.Code code = ((FirebaseFirestoreException) task.getException()).getCode();
                if (code == FirebaseFirestoreException.Code.FAILED_PRECONDITION) message = R.string.post_edit_conflict;
                if (code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                        || code == FirebaseFirestoreException.Code.NOT_FOUND) message = R.string.post_edit_unavailable;
            }
            binding.editorStatus.setText(R.string.post_edit_status);
            Toast.makeText(host, message, Toast.LENGTH_LONG).show();
        });
    }

    private void setEditable(Screen15PostCreateBinding binding, boolean enabled) {
        binding.titleInput.setEnabled(enabled);
        binding.bodyInput.setEnabled(enabled);
        binding.categorySpinner.setEnabled(enabled);
        binding.buttonSubmit.setEnabled(enabled);
    }

    /** 화면을 회전해도 편집을 시작한 버전과 진행 중인 저장 요청을 유지합니다. */
    public static class EditDraft extends ViewModel {
        private static final String VERSION = "originalUpdatedAt";
        private final SavedStateHandle state;
        private Task<Void> pending;

        public EditDraft(SavedStateHandle state) {
            this.state = state;
        }
    }
}
