package com.example.mealcare.community;

import android.app.Dialog;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.os.BundleCompat;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.example.mealcare.R;
import com.example.mealcare.data.CommentRepository;
import com.example.mealcare.data.model.Comment;
import com.example.mealcare.databinding.DialogCommentEditBinding;
import com.google.android.gms.tasks.Task;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.FirebaseFirestoreException;

/** 상세 화면에서 여는 댓글 수정창과 삭제 확인창입니다. */
public class CommunityActionDialog extends DialogFragment {
    static final String CONFIRM_POST_DELETE = "confirmPostDelete";
    static final String COMMENT_CHANGED = "commentChanged";
    static final String RECHECK_POST = "recheckPost";
    private static final String QUESTION = "deleteQuestion";
    private static final String BODY = "commentBody";
    private static final String COMMENT_ID = "commentId";
    private static final String ORIGINAL_UPDATED_AT = "originalUpdatedAt";
    private DialogCommentEditBinding editBinding;

    static CommunityActionDialog confirmDelete(int question) {
        Bundle args = new Bundle();
        args.putInt(QUESTION, question);
        return withArguments(args);
    }

    static CommunityActionDialog confirmPostDelete(@Nullable String postId) {
        CommunityActionDialog dialog = confirmDelete(R.string.post_delete_question);
        dialog.requireArguments().putString(PostDetailFragment.ARG_POST_ID, postId);
        return dialog;
    }

    static CommunityActionDialog confirmCommentDelete(Comment comment) {
        CommunityActionDialog dialog = confirmDelete(R.string.comment_delete_question);
        Bundle args = dialog.requireArguments();
        args.putString(PostDetailFragment.ARG_POST_ID, comment.getPostId());
        args.putString(COMMENT_ID, comment.getCommentId());
        return dialog;
    }

    static CommunityActionDialog editComment(@Nullable CharSequence body) {
        Bundle args = new Bundle();
        args.putString(BODY, body == null ? "" : body.toString());
        return withArguments(args);
    }

    static CommunityActionDialog editComment(Comment comment) {
        CommunityActionDialog dialog = editComment(comment.getBody());
        Bundle args = dialog.requireArguments();
        args.putString(PostDetailFragment.ARG_POST_ID, comment.getPostId());
        args.putString(COMMENT_ID, comment.getCommentId());
        args.putParcelable(ORIGINAL_UPDATED_AT, comment.getUpdatedAt());
        return dialog;
    }

    private static CommunityActionDialog withArguments(Bundle args) {
        CommunityActionDialog dialog = new CommunityActionDialog();
        dialog.setArguments(args);
        return dialog;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Bundle args = requireArguments();
        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext())
                .setNegativeButton(android.R.string.cancel, null);
        if (args.containsKey(QUESTION)) {
            builder.setTitle(args.getInt(QUESTION));
            if (args.containsKey(COMMENT_ID)) {
                return builder.setPositiveButton(R.string.community_delete, null).create();
            }
            if (args.getString(PostDetailFragment.ARG_POST_ID) != null) {
                return builder.setPositiveButton(R.string.community_delete, (dialog, which) ->
                        getParentFragmentManager().setFragmentResult(CONFIRM_POST_DELETE, args)).create();
            }
            return builder.setMessage(R.string.community_view_only)
                    .setPositiveButton(R.string.community_delete, null)
                    .create();
        }

        if (!args.containsKey(COMMENT_ID)) builder.setMessage(R.string.community_view_only);
        editBinding = DialogCommentEditBinding.inflate(getLayoutInflater());
        editBinding.editCommentBody.setText(args.getString(BODY));
        editBinding.editCommentBody.setSelection(editBinding.editCommentBody.length());
        return builder.setTitle(R.string.comment_edit_heading)
                .setView(editBinding.getRoot())
                .setPositiveButton(R.string.community_edit_done, null)
                .create();
    }

    @Override
    public void onStart() {
        super.onStart();
        Bundle args = requireArguments();
        boolean deleting = args.containsKey(QUESTION);
        if (deleting && !args.containsKey(COMMENT_ID)) return;
        AlertDialog dialog = (AlertDialog) requireDialog();
        CommentRequest request = new ViewModelProvider(this).get(CommentRequest.class);
        // 기본 확인 버튼은 즉시 닫히므로, 입력 검증과 저장이 성공한 뒤 직접 닫습니다.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (request.pending != null) return;
            String postId = args.getString(PostDetailFragment.ARG_POST_ID);
            String commentId = args.getString(COMMENT_ID);
            if (deleting) {
                request.pending = new CommentRepository().deleteComment(postId, commentId);
            } else {
                String text = editBinding.editCommentBody.getText().toString().trim();
                if (CommentRepository.isBlankBody(text)) {
                    editBinding.editCommentBody.setError(getString(R.string.comment_input_hint));
                    editBinding.editCommentBody.requestFocus();
                    return;
                }
                if (commentId == null) {
                    Toast.makeText(requireContext(), R.string.community_view_only, Toast.LENGTH_SHORT).show();
                    dismiss();
                    return;
                }
                Timestamp version = BundleCompat.getParcelable(args, ORIGINAL_UPDATED_AT, Timestamp.class);
                request.pending = new CommentRepository().updateComment(postId, commentId, version, text);
            }
            observeSave(dialog, request, deleting);
        });
        if (request.pending != null) observeSave(dialog, request, deleting);
        else setSaving(dialog, false, deleting);
    }

    private void observeSave(AlertDialog dialog, CommentRequest request, boolean deleting) {
        setSaving(dialog, true, deleting);
        request.pending.addOnCompleteListener(requireActivity(), task -> {
            if (getDialog() != dialog || request.pending != task || isStateSaved()) return;
            request.pending = null;
            if (task.isSuccessful()) {
                refreshDetail(deleting);
                dismiss();
                return;
            }
            setSaving(dialog, false, deleting);
            int message = deleting ? R.string.comment_delete_failed : R.string.comment_edit_failed;
            if (task.getException() instanceof FirebaseFirestoreException) {
                FirebaseFirestoreException.Code code = ((FirebaseFirestoreException) task.getException()).getCode();
                if (code == FirebaseFirestoreException.Code.FAILED_PRECONDITION) {
                    message = deleting ? R.string.comment_count_inconsistent : R.string.comment_edit_conflict;
                    refreshDetail(deleting);
                } else if (code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                        || code == FirebaseFirestoreException.Code.NOT_FOUND) {
                    message = deleting ? R.string.comment_delete_unavailable : R.string.comment_edit_unavailable;
                    refreshDetail(true);
                    if (deleting) dismiss();
                }
            }
            if (deleting) {
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
            } else {
                editBinding.editCommentBody.requestFocus();
                editBinding.editCommentBody.setError(getString(message));
            }
        });
    }

    private void setSaving(AlertDialog dialog, boolean saving, boolean deleting) {
        setCancelable(!saving);
        if (editBinding != null) editBinding.editCommentBody.setEnabled(!saving);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!saving);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!saving);
        int action = deleting ? R.string.community_delete : R.string.community_edit_done;
        int progress = deleting ? R.string.comment_deleting : R.string.comment_edit_saving;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(saving ? progress : action);
    }

    private void refreshDetail(boolean recheckPost) {
        Bundle result = new Bundle();
        result.putString(PostDetailFragment.ARG_POST_ID, requireArguments().getString(PostDetailFragment.ARG_POST_ID));
        result.putBoolean(RECHECK_POST, recheckPost);
        getParentFragmentManager().setFragmentResult(COMMENT_CHANGED, result);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        editBinding = null;
    }

    /** 화면을 회전해도 댓글 수정·삭제 요청의 결과를 이어서 받습니다. */
    public static class CommentRequest extends ViewModel {
        private Task<Void> pending;
    }
}
