package com.example.mealcare.community;

import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.fragment.app.Fragment;

import com.example.mealcare.R;
import com.example.mealcare.data.model.Post;
import com.example.mealcare.data.model.PostCategory;
import com.example.mealcare.databinding.Screen16PostDetailsBinding;
import com.google.firebase.auth.FirebaseAuth;

public class PostDetailFragment extends Fragment {
    static final String ARG_POST_ID = "postId";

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
        binding.buttonBack.setOnClickListener(v -> getParentFragmentManager().popBackStack());
        // 댓글 입력 양식을 미리 볼 수 있습니다. 등록 버튼은 안내만 표시합니다.
        binding.commentSubmit.setOnClickListener(v -> {
            if (binding.commentInput.getText().toString().trim().isEmpty()) {
                binding.commentInput.setError(getString(R.string.comment_input_hint));
                binding.commentInput.requestFocus();
                return;
            }
            Toast.makeText(requireContext(), R.string.community_view_only, Toast.LENGTH_SHORT).show();
        });
        showContent(binding);
    }

    void showContent(Screen16PostDetailsBinding binding) {
        // 목록에서 이미 읽은 글의 제목과 본문 전체를 표시합니다.
        CommunityMainActivity host = (CommunityMainActivity) requireActivity();
        String postId = requireArguments().getString(ARG_POST_ID);
        host.getPosts().observe(getViewLifecycleOwner(), posts -> {
            binding.postMenu.setVisibility(View.GONE);
            binding.detailContent.setVisibility(View.GONE);
            binding.heading.setText(R.string.post_detail_heading);
            if (posts == null) return;
            for (Post post : posts) {
                if (post.getPostId().equals(postId)) {
                    bindPost(binding, post, host);
                    binding.detailContent.setVisibility(View.VISIBLE);
                    return;
                }
            }
            binding.heading.setText(R.string.post_detail_unavailable);
        });
    }

    private void bindPost(Screen16PostDetailsBinding binding, Post post, CommunityMainActivity host) {
        PostCategory category = PostCategory.fromCode(post.getCategory());
        binding.postCategory.setText(category == null ? post.getCategory() : category.getDisplayName());
        binding.postTitle.setText(post.getTitle());
        binding.postBody.setText(post.getBody());
        binding.postCommentCount.setText(getString(R.string.post_comment_count, post.getCommentCount()));
        binding.commentEmpty.setText(post.getCommentCount() == 0 ? R.string.comment_empty : R.string.comment_list_pending);
        if (post.getAuthorUid().equals(FirebaseAuth.getInstance().getUid())) {
            showPostMenu(binding, post.getPostId());
        }
        binding.postTime.setText(post.getCreatedAt() == null ? "" :
                DateFormat.format("yyyy.MM.dd · HH:mm", post.getCreatedAt().toDate()));
        binding.postAuthor.setText(R.string.community_author);
        host.getNickname(post.getAuthorUid()).addOnSuccessListener(host, name -> {
            if (getView() == binding.getRoot()) binding.postAuthor.setText(name);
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
        }, R.string.post_delete_question));
    }

    // 같은 메뉴를 쓰되 글은 수정 화면으로, 댓글은 수정 대화상자로 이동합니다.
    void openMenu(View anchor, Runnable edit, int deleteQuestion) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.inflate(R.menu.community_edit_delete);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.actionEdit) {
                edit.run();
            } else {
                CommunityActionDialog.confirmDelete(deleteQuestion).show(getChildFragmentManager(), "delete");
            }
            return true;
        });
        menu.show();
    }
}
