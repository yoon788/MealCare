package com.example.mealcare.community;

import android.view.View;

import com.example.mealcare.R;
import com.example.mealcare.data.model.PostCategory;
import com.example.mealcare.databinding.ItemPostCommentBinding;
import com.example.mealcare.databinding.Screen16PostDetailsBinding;

/** 예시 카드를 누르면 기존 상세 레이아웃에 로컬 문구만 표시합니다. */
public class PostPreviewFragment extends PostDetailFragment {
    static final PostCategory CATEGORY = PostCategory.LIFE_TIP;
    static final int COMMENT_COUNT = 2;

    @Override
    void showContent(Screen16PostDetailsBinding binding) {
        binding.postCategory.setText(CATEGORY.getDisplayName());
        binding.postTitle.setText(R.string.post_preview_title);
        binding.postBody.setText(R.string.post_preview_body);
        binding.postAuthor.setText(R.string.post_preview_author);
        binding.postTime.setVisibility(View.GONE);
        binding.postCommentCount.setText(getString(R.string.post_comment_count, COMMENT_COUNT));
        binding.commentEmpty.setVisibility(View.GONE);
        showPostMenu(binding, null);
        // 다른 회원 댓글과 내 댓글을 한 줄씩 보여 줍니다. 관리 메뉴는 내 댓글에만 붙입니다.
        addComment(binding, R.string.comment_preview_reader, R.string.comment_preview_first, "13:20", false);
        addComment(binding, R.string.post_preview_author, R.string.comment_preview_reply, "13:30", true);
    }

    private void addComment(Screen16PostDetailsBinding binding, int author, int body, String time,
                            boolean mine) {
        ItemPostCommentBinding row = ItemPostCommentBinding.inflate(getLayoutInflater(), binding.commentList, true);
        row.commentAuthor.setText(author);
        row.commentBody.setText(body);
        row.commentTime.setText(time);
        if (mine) {
            row.commentMenu.setVisibility(View.VISIBLE);
            row.commentMenu.setOnClickListener(v -> openMenu(v, () ->
                    CommunityActionDialog.editComment(row.commentBody.getText()).show(getChildFragmentManager(), "editComment"),
                    CommunityActionDialog.confirmDelete(R.string.comment_delete_question)));
        }
    }
}
