package com.example.mealcare.community;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.mealcare.DailyRecordActivity;
import com.example.mealcare.LoginActivity;
import com.example.mealcare.MedicationManagementActivity;
import com.example.mealcare.R;
import com.example.mealcare.data.CareLinkRepository;
import com.example.mealcare.data.PostRepository;
import com.example.mealcare.data.UserRepository;
import com.example.mealcare.data.model.Post;
import com.example.mealcare.data.model.User;
import com.example.mealcare.databinding.ActivityMainNavigationBinding;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.snackbar.Snackbar;
import com.google.firebase.auth.FirebaseAuth;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class CommunityMainActivity extends AppCompatActivity {
    private static final String EXTRA_HOME_UID = "homeUid";

    private final PostRepository postRepository = new PostRepository();
    private final UserRepository userRepository = new UserRepository();
    private final MutableLiveData<List<Post>> posts = new MutableLiveData<>();
    private final Map<String, Task<User>> publicProfiles = new HashMap<>();
    private String profileViewerUid;
    private Task<List<Post>> latestPostsRequest;
    private Task<String> medicationRoleRequest;

    /** 환자·보호자 홈에서 목록을 열 때 돌아갈 홈의 계정을 기억합니다. */
    public static void openFromHome(Activity home, String uid) {
        Intent intent = new Intent(home, CommunityMainActivity.class);
        intent.putExtra(EXTRA_HOME_UID, uid);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        home.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());

        ActivityMainNavigationBinding host = ActivityMainNavigationBinding.inflate(getLayoutInflater());
        setContentView(host.getRoot());
        // 처음 열 때만 목록을 넣습니다. 화면 회전 후에는 상세 화면과 뒤로 가기 기록도 복원됩니다.
        if (savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                    .setReorderingAllowed(true)
                    .add(R.id.tabContent, CommunityListFragment.class, null)
                    .commit();
        }

        host.bottomNavigation.setSelectedItemId(R.id.tab_community);
        host.bottomNavigation.setOnItemSelectedListener(item -> {
            if (isFinishing()) return false;
            int id = item.getItemId();
            if (id == R.id.tab_home) returnToHome();
            if (id == R.id.tab_medication) openMedication(host.bottomNavigation);
            if (id == R.id.tab_record) openRecord();
            return id == R.id.tab_community;
        });

        ViewCompat.setOnApplyWindowInsetsListener(host.getRoot(), (view, insets) -> {
            // 키보드가 열리면 하단 탭 자리를 돌려주고 입력란을 키보드 위에 둡니다.
            int ime = WindowInsetsCompat.Type.ime();
            Insets edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() | ime);
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            host.bottomNavigation.setVisibility(insets.isVisible(ime) ? View.GONE : View.VISIBLE);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    private void returnToHome() {
        String uid = FirebaseAuth.getInstance().getUid();
        // 같은 계정의 홈이 아래에 있으면 커뮤니티만 닫아 기존 홈으로 돌아갑니다.
        if (uid != null && uid.equals(getIntent().getStringExtra(EXTRA_HOME_UID)) && !isTaskRoot()) {
            finish();
            return;
        }
        // 단독 실행이나 계정 변경 시에는 로그인 화면의 자동 로그인·역할 분기를 사용합니다.
        Intent login = new Intent(this, LoginActivity.class);
        login.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(login);
        finish();
    }

    private void openMedication(BottomNavigationView navigation) {
        String uid = FirebaseAuth.getInstance().getUid();
        if (uid == null) {
            returnToHome();
            return;
        }
        if (medicationRoleRequest != null) return;
        Fragment page = getSupportFragmentManager().findFragmentById(R.id.tabContent);
        // 복약 관리 화면은 로그인 UID를 환자 UID로 사용하므로 계정 역할을 먼저 확인합니다.
        medicationRoleRequest = userRepository.getLoginRole(uid);
        medicationRoleRequest.addOnCompleteListener(this, task -> {
            if (task != medicationRoleRequest) return;
            medicationRoleRequest = null;
            if (isFinishing() || !hasWindowFocus() || !uid.equals(FirebaseAuth.getInstance().getUid())
                    || page != getSupportFragmentManager().findFragmentById(R.id.tabContent)) return;

            String role = task.isSuccessful() ? task.getResult() : null;
            if (UserRepository.ROLE_PATIENT.equals(role)) {
                startActivity(new Intent(this, MedicationManagementActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP));
            } else if (UserRepository.ROLE_CAREGIVER.equals(role)) {
                Snackbar.make(navigation, R.string.community_caregiver_medication, Snackbar.LENGTH_LONG)
                        .setAnchorView(navigation)
                        .setAction(R.string.community_view_at_home, v -> {
                            if (navigation.getMenu().findItem(R.id.tab_home).isEnabled()) returnToHome();
                        }).show();
            } else {
                Toast.makeText(this, R.string.community_role_check_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    // 기록 탭 (김태희): 환자는 본인 기록, 보호자는 연결된 환자의 기록
    private void openRecord() {
        String uid = FirebaseAuth.getInstance().getUid();
        if (uid == null) {
            returnToHome();
            return;
        }
        userRepository.getLoginRole(uid).addOnCompleteListener(this, task -> {
            if (isFinishing()) return;
            String role = task.isSuccessful() ? task.getResult() : null;
            if (UserRepository.ROLE_PATIENT.equals(role)) {
                startActivity(new Intent(this, DailyRecordActivity.class));
            } else if (UserRepository.ROLE_CAREGIVER.equals(role)) {
                new CareLinkRepository().getMyCareLinks().addOnSuccessListener(links -> {
                    if (links.isEmpty()) {
                        Toast.makeText(this, "먼저 환자와 연결하세요.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    startActivity(new Intent(this, DailyRecordActivity.class)
                            .putExtra("patientUid", links.get(0).getPatientUid()));
                });
            } else {
                Toast.makeText(this, R.string.community_role_check_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    // 저장 중에는 두 이동 탭을 잠그고, 이미 눌렀던 복약 탭의 늦은 응답도 무시합니다.
    void setNavigationEnabled(boolean enabled) {
        if (!enabled) medicationRoleRequest = null;
        BottomNavigationView navigation = findViewById(R.id.bottomNavigation);
        navigation.getMenu().findItem(R.id.tab_home).setEnabled(enabled);
        navigation.getMenu().findItem(R.id.tab_medication).setEnabled(enabled);
        navigation.getMenu().findItem(R.id.tab_record).setEnabled(enabled);
    }

    @Override
    protected void onPause() {
        medicationRoleRequest = null;
        super.onPause();
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 화면에 돌아오면 현재 계정으로 공개 게시글을 다시 읽습니다.
        publicProfiles.clear();
        posts.setValue(null);
        refreshPosts();
    }

    // 수정 화면은 같은 Activity 안에 있으므로 저장 직후에도 목록을 다시 읽습니다.
    void refreshPosts() {
        latestPostsRequest = postRepository.getPosts();
        latestPostsRequest.addOnCompleteListener(this, task -> {
            if (task != latestPostsRequest) return;
            if (task.isSuccessful()) {
                posts.setValue(task.getResult());
            } else {
                Log.w("CommunityMainActivity", "게시글 조회 실패", task.getException());
                Toast.makeText(this, R.string.community_posts_load_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    // 두 프래그먼트가 같은 목록과 공개 닉네임 조회 결과를 사용합니다.
    LiveData<List<Post>> getPosts() {
        return posts;
    }

    // 삭제에 성공한 글은 목록으로 돌아가기 전에 빼고 서버 목록을 다시 확인합니다.
    void removeDeletedPost(String postId) {
        List<Post> visible = posts.getValue();
        if (visible != null) {
            List<Post> remaining = new ArrayList<>(visible);
            remaining.removeIf(post -> postId.equals(post.getPostId()));
            posts.setValue(remaining);
        }
        refreshPosts();
    }

    // 목록과 상세에서 같은 작성자를 보면 닉네임과 사진 경로를 한 번만 읽습니다.
    Task<User> getPublicProfile(String authorUid) {
        String viewer = FirebaseAuth.getInstance().getUid();
        if (!Objects.equals(profileViewerUid, viewer)) {
            publicProfiles.clear();
            profileViewerUid = viewer;
        }
        Task<User> profile = publicProfiles.get(authorUid);
        if (profile == null || (profile.isComplete() && !profile.isSuccessful())) {
            profile = userRepository.getPublicProfile(authorUid);
            publicProfiles.put(authorUid, profile);
        }
        return profile;
    }

    Task<String> getNickname(String authorUid) {
        return getPublicProfile(authorUid).onSuccessTask(Runnable::run, author -> Tasks.forResult(author.getNickname()));
    }
}
