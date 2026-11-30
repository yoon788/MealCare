package com.example.mealcare.community;

import android.app.Dialog;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;

import com.example.mealcare.R;
import com.example.mealcare.databinding.DialogCommentEditBinding;

/** 상세 화면에서 여는 댓글 수정창과 삭제 확인창입니다. */
public class CommunityActionDialog extends DialogFragment {
    private static final String QUESTION = "deleteQuestion";
    private static final String BODY = "commentBody";

    static CommunityActionDialog confirmDelete(int question) {
        Bundle args = new Bundle();
        args.putInt(QUESTION, question);
        return withArguments(args);
    }

    static CommunityActionDialog editComment(CharSequence body) {
        Bundle args = new Bundle();
        args.putString(BODY, body.toString());
        return withArguments(args);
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
                .setNegativeButton(android.R.string.cancel, null)
                .setMessage(R.string.community_view_only);
        if (args.containsKey(QUESTION)) {
            return builder.setTitle(args.getInt(QUESTION))
                    .setPositiveButton(R.string.community_delete, null)
                    .create();
        }

        DialogCommentEditBinding binding = DialogCommentEditBinding.inflate(getLayoutInflater());
        binding.editCommentBody.setText(args.getString(BODY));
        binding.editCommentBody.setSelection(binding.editCommentBody.length());
        AlertDialog dialog = builder.setTitle(R.string.comment_edit_heading)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.community_edit_done, null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    if (binding.editCommentBody.getText().toString().trim().isEmpty()) {
                        binding.editCommentBody.setError(getString(R.string.comment_input_hint));
                        return;
                    }
                    Toast.makeText(requireContext(), R.string.community_view_only, Toast.LENGTH_SHORT).show();
                    dismiss();
                }));
        return dialog;
    }
}
