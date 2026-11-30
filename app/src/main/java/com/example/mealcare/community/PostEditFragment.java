package com.example.mealcare.community;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.example.mealcare.R;
import com.example.mealcare.data.model.Post;
import com.example.mealcare.data.model.PostCategory;
import com.example.mealcare.databinding.Screen15PostCreateBinding;
import com.google.firebase.auth.FirebaseAuth;

/** 작성 화면의 XML을 재사용합니다. 수정 양식에는 게시글 생성·저장 리스너가 없습니다. */
public class PostEditFragment extends Fragment {
    private static final String FORM_FILLED = "formFilled";
    private boolean formFilled;

    public PostEditFragment() {
        super(R.layout.screen_15_post_create);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Screen15PostCreateBinding binding = Screen15PostCreateBinding.bind(view);
        binding.editorHeading.setText(R.string.post_edit_heading);
        binding.editorStatus.setText(R.string.post_edit_status);
        binding.authorAccount.setText(R.string.community_view_only);
        binding.buttonBack.setOnClickListener(v -> getParentFragmentManager().popBackStack());
        binding.buttonSubmit.setText(R.string.community_edit_done);
        binding.buttonSubmit.setOnClickListener(v -> {
            if (binding.categorySpinner.getSelectedItemPosition() <= 0) {
                Toast.makeText(requireContext(), R.string.post_select_category, Toast.LENGTH_SHORT).show();
                return;
            }
            if (binding.titleInput.getText().toString().trim().isEmpty()) {
                binding.titleInput.setError(getString(R.string.post_enter_title));
                binding.titleInput.requestFocus();
                return;
            }
            if (binding.bodyInput.getText().toString().trim().isEmpty()) {
                binding.bodyInput.setError(getString(R.string.post_enter_body));
                binding.bodyInput.requestFocus();
                return;
            }
            Toast.makeText(requireContext(), R.string.community_view_only, Toast.LENGTH_SHORT).show();
            getParentFragmentManager().popBackStack();
        });

        // 화면 회전으로 복원한 초안은 원래 게시글로 덮어쓰지 않습니다.
        formFilled = savedInstanceState != null && savedInstanceState.getBoolean(FORM_FILLED);
        String postId = requireArguments().getString(PostDetailFragment.ARG_POST_ID);
        if (postId == null) {
            binding.authorNickname.setText(R.string.post_preview_author);
            fillForm(binding, PostPreviewFragment.CATEGORY,
                    getString(R.string.post_preview_title), getString(R.string.post_preview_body));
            return;
        }

        CommunityMainActivity host = (CommunityMainActivity) requireActivity();
        host.getPosts().observe(getViewLifecycleOwner(), posts -> {
            setEditable(binding, false);
            if (posts == null) return;
            for (Post post : posts) {
                if (postId.equals(post.getPostId()) && post.getAuthorUid().equals(FirebaseAuth.getInstance().getUid())) {
                    binding.editorHeading.setText(R.string.post_edit_heading);
                    fillForm(binding, PostCategory.fromCode(post.getCategory()), post.getTitle(), post.getBody());
                    setEditable(binding, true);
                    host.getNickname(post.getAuthorUid()).addOnSuccessListener(host, name -> {
                        if (getView() == view) binding.authorNickname.setText(name);
                    });
                    return;
                }
            }
            binding.editorHeading.setText(R.string.post_detail_unavailable);
        });
    }

    private void setEditable(Screen15PostCreateBinding binding, boolean enabled) {
        binding.titleInput.setEnabled(enabled);
        binding.bodyInput.setEnabled(enabled);
        binding.categorySpinner.setEnabled(enabled);
        binding.buttonSubmit.setEnabled(enabled);
    }

    private void fillForm(Screen15PostCreateBinding binding, PostCategory category, String title, String body) {
        if (formFilled) return;
        binding.titleInput.setText(title);
        binding.bodyInput.setText(body);
        for (int i = 0; category != null && i < binding.categorySpinner.getCount(); i++) {
            if (category.getDisplayName().equals(binding.categorySpinner.getItemAtPosition(i))) {
                binding.categorySpinner.setSelection(i);
                break;
            }
        }
        formFilled = true;
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(FORM_FILLED, formFilled);
    }
}
