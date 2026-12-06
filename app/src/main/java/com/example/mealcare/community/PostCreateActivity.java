package com.example.mealcare.community;

import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.example.mealcare.R;
import com.example.mealcare.data.PostRepository;
import com.example.mealcare.data.UserRepository;
import com.example.mealcare.data.model.PostCategory;
import com.example.mealcare.databinding.Screen15PostCreateBinding;
import com.google.android.gms.tasks.Task;

import java.util.UUID;

public class PostCreateActivity extends AppCompatActivity {
    private Screen15PostCreateBinding binding;
    private final PostRepository posts = new PostRepository();
    private Draft draft;

    // 저장 요청이 진행 중이면 완료 여부를 확인한 뒤 목록으로 돌아갑니다.
    private final OnBackPressedCallback waitForSave = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            Toast.makeText(PostCreateActivity.this, R.string.post_submitting, Toast.LENGTH_SHORT).show();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = Screen15PostCreateBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        draft = new ViewModelProvider(this).get(Draft.class);
        getOnBackPressedDispatcher().addCallback(this, waitForSave);
        binding.buttonBack.setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        binding.buttonSubmit.setOnClickListener(v -> submitPost());
    }

    @Override
    protected void onStart() {
        super.onStart();
        new UserRepository().getCurrentUser().addOnSuccessListener(this, user -> {
            binding.authorNickname.setText(user.getNickname());
            binding.authorAccount.setText(UserRepository.ROLE_CAREGIVER.equals(user.getRole())
                    ? R.string.post_caregiver_compose : R.string.post_patient_compose);
        });
        // 화면 회전이나 앱 전환 후에도 진행 중이던 같은 요청의 결과를 받습니다.
        setSaving(draft.pending != null);
        if (draft.pending != null) observeSave();
    }

    private void submitPost() {
        if (draft.pending != null) return;
        // Spinner의 한글 표시 이름을 Repository가 받는 PostCategory로 바꿉니다.
        PostCategory category = selectedCategory();
        if (category == null) {
            Toast.makeText(this, R.string.post_select_category, Toast.LENGTH_SHORT).show();
            binding.categorySpinner.requestFocus();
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

        // 작성자 UID와 등록 시각은 Repository에서 채웁니다. 같은 초안의 재시도에는 같은 ID를 씁니다.
        setSaving(true);
        draft.pending = posts.createPost(draft.id, category, title, body);
        observeSave();
    }

    private PostCategory selectedCategory() {
        Object selected = binding.categorySpinner.getSelectedItem();
        for (PostCategory category : PostCategory.values()) {
            if (category.getDisplayName().equals(selected)) return category;
        }
        return null;
    }

    private void observeSave() {
        draft.pending.addOnCompleteListener(this, task -> {
            draft.pending = null;
            if (task.isSuccessful()) {
                // 목록의 onStart()가 Firestore를 다시 읽으므로 여기서 카드를 직접 추가할 필요가 없습니다.
                finish();
                return;
            }
            setSaving(false);
            Exception error = task.getException();
            Log.w("PostCreateActivity", "게시글 등록 실패", error);
            String reason = error == null || error.getMessage() == null ? "" : error.getMessage();
            Toast.makeText(this, getString(R.string.post_submit_failed, reason), Toast.LENGTH_LONG).show();
        });
    }

    private void setSaving(boolean saving) {
        binding.categorySpinner.setEnabled(!saving);
        binding.titleInput.setEnabled(!saving);
        binding.bodyInput.setEnabled(!saving);
        binding.buttonSubmit.setEnabled(!saving);
        binding.buttonSubmit.setText(saving ? R.string.post_submitting : R.string.post_submit);
        waitForSave.setEnabled(saving);
    }

    /** 화면을 다시 그려도 저장 중인 Task를 유지합니다. 프로세스가 복원되면 초안 ID로 재시도할 수 있습니다. */
    public static class Draft extends ViewModel {
        private final UUID id;
        private Task<String> pending;

        public Draft(SavedStateHandle state) {
            UUID saved = state.get("draftId");
            id = saved == null ? UUID.randomUUID() : saved;
            state.set("draftId", id);
        }
    }
}
