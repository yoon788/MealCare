package com.example.mealcare.community;

import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.mealcare.BuildConfig;
import com.example.mealcare.R;
import com.example.mealcare.data.model.Post;
import com.example.mealcare.data.model.PostCategory;
import com.example.mealcare.databinding.ItemPostBinding;
import com.example.mealcare.databinding.Screen14CommunityBinding;
import com.google.android.gms.tasks.Task;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class CommunityListFragment extends Fragment {
    private static final String STATE_CATEGORY = "selectedCategory";
    private PostCategory selectedCategory; // null이면 전체 글을 표시합니다.

    public CommunityListFragment() {
        super(R.layout.screen_14_community);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            selectedCategory = PostCategory.fromCode(savedInstanceState.getString(STATE_CATEGORY));
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (selectedCategory != null) outState.putString(STATE_CATEGORY, selectedCategory.getCode());
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Screen14CommunityBinding binding = Screen14CommunityBinding.bind(view);
        binding.postList.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.buttonWritePost.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), PostCreateActivity.class)));

        // 글쓰기에서 사용하는 분류를 모두 표시하므로 글이 없는 분류도 선택할 수 있습니다.
        addCategoryChip(binding.categoryFilters, null);
        for (PostCategory category : PostCategory.values()) {
            addCategoryChip(binding.categoryFilters, category);
        }
        binding.categoryFilters.setOnCheckedStateChangeListener((group, ids) -> {
            if (ids.isEmpty()) return;
            Chip checked = group.findViewById(ids.get(0));
            selectedCategory = (PostCategory) checked.getTag();
            showPosts(binding, host().getPosts().getValue());
        });

        // 작성 화면에서 돌아오면 Activity가 다시 읽은 최신 목록을 표시합니다.
        host().getPosts().observe(getViewLifecycleOwner(), posts -> showPosts(binding, posts));
    }

    private void addCategoryChip(ChipGroup group, @Nullable PostCategory category) {
        Chip chip = (Chip) getLayoutInflater().inflate(R.layout.item_post_category, group, false);
        chip.setId(View.generateViewId());
        chip.setTag(category);
        chip.setText(category == null ? getString(R.string.community_all_categories) : category.getDisplayName());
        group.addView(chip);
        if (category == selectedCategory) group.check(chip.getId());
    }

    private void showPosts(Screen14CommunityBinding binding, @Nullable List<Post> posts) {
        // 이미 받은 목록에서 분류하므로 카테고리를 바꿔도 Firestore를 다시 조회하지 않습니다.
        List<Post> visible = posts == null ? Collections.emptyList() : posts;
        if (selectedCategory != null && posts != null) {
            visible = new ArrayList<>();
            for (Post post : posts) {
                if (selectedCategory.getCode().equals(post.getCategory())) visible.add(post);
            }
        }
        // 디버그에서는 실제 글 뒤에 예시 카드 한 장을 붙입니다. 로딩 중에도 열 수 있습니다.
        boolean showPreview = BuildConfig.DEBUG
                && (selectedCategory == null || selectedCategory == PostPreviewFragment.CATEGORY);
        PostAdapter adapter = new PostAdapter(visible, showPreview);
        binding.postList.setAdapter(adapter);
        binding.emptyPosts.setText(selectedCategory == null
                ? R.string.community_no_posts : R.string.community_no_category_posts);
        binding.emptyPosts.setVisibility(posts != null && adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
    }

    private void openDetail(Fragment detail) {
        getParentFragmentManager().beginTransaction()
                .setReorderingAllowed(true)
                .replace(R.id.tabContent, detail)
                .addToBackStack(null)
                .commit();
    }

    private CommunityMainActivity host() {
        return (CommunityMainActivity) requireActivity();
    }

    private class PostAdapter extends RecyclerView.Adapter<PostViewHolder> {
        private final List<Post> posts;
        private final boolean showPreview;

        PostAdapter(List<Post> posts, boolean showPreview) {
            this.posts = posts;
            this.showPreview = showPreview;
        }

        @NonNull
        @Override
        public PostViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            return new PostViewHolder(ItemPostBinding.inflate(inflater, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull PostViewHolder holder, int position) {
            if (position == posts.size()) {
                holder.bindPreview();
                holder.itemView.setOnClickListener(v -> openDetail(new PostPreviewFragment()));
                return;
            }
            Post post = posts.get(position);
            // 선택한 글의 ID를 상세 화면에 전달하고, 뒤로 가면 목록이 복원됩니다.
            holder.itemView.setOnClickListener(v -> openDetail(PostDetailFragment.forPost(post.getPostId())));
            Task<String> nickname = host().getNickname(post.getAuthorUid());
            if (nickname.isSuccessful()) {
                holder.bind(post, nickname.getResult());
            } else {
                holder.bind(post, getString(R.string.community_author));
                nickname.addOnSuccessListener(requireActivity(), name -> {
                    // 조회 중 스크롤로 다른 글에 재사용된 카드는 갱신하지 않습니다.
                    if (holder.boundPost == post) holder.showByline(post, name);
                });
            }
        }

        @Override
        public int getItemCount() {
            return posts.size() + (showPreview ? 1 : 0);
        }
    }

    private static final class PostViewHolder extends RecyclerView.ViewHolder {
        private final ItemPostBinding binding;
        private Post boundPost;

        PostViewHolder(ItemPostBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bindPreview() {
            boundPost = null;
            binding.postCategory.setText(PostPreviewFragment.CATEGORY.getDisplayName());
            binding.postTitle.setText(R.string.post_preview_title);
            binding.postBody.setText(R.string.post_preview_body);
            binding.postByline.setText(R.string.post_preview_author);
            binding.postCommentCount.setText(itemView.getResources().getString(
                    R.string.post_comment_count, PostPreviewFragment.COMMENT_COUNT));
        }

        void bind(Post post, String nickname) {
            boundPost = post;
            PostCategory category = PostCategory.fromCode(post.getCategory());
            binding.postCategory.setText(category == null ? post.getCategory() : category.getDisplayName());
            binding.postTitle.setText(post.getTitle());
            binding.postBody.setText(post.getBody());
            binding.postCommentCount.setText(itemView.getResources().getString(
                    R.string.post_comment_count, post.getCommentCount()));
            showByline(post, nickname);
        }

        void showByline(Post post, String nickname) {
            if (post.getCreatedAt() == null) {
                binding.postByline.setText(nickname);
                return;
            }
            CharSequence time = DateFormat.format("HH:mm", post.getCreatedAt().toDate());
            binding.postByline.setText(itemView.getResources().getString(R.string.community_byline, nickname, time));
        }
    }
}
