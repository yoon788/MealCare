package com.example.mealcare.community;

import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.mealcare.R;
import com.example.mealcare.data.PostRepository;
import com.example.mealcare.data.UserRepository;
import com.example.mealcare.data.model.Post;
import com.example.mealcare.databinding.ActivityMainNavigationBinding;
import com.google.android.gms.tasks.Task;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CommunityMainActivity extends AppCompatActivity {

    private final PostRepository postRepository = new PostRepository();
    private final UserRepository userRepository = new UserRepository();
    private final MutableLiveData<List<Post>> posts = new MutableLiveData<>();
    private final Map<String, Task<String>> nicknames = new HashMap<>();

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
        // 다른 탭의 화면이 연결될 때까지 현재 화면의 선택 표시를 유지합니다.
        host.bottomNavigation.setOnItemSelectedListener(item -> item.getItemId() == R.id.tab_community);

        ViewCompat.setOnApplyWindowInsetsListener(host.getRoot(), (view, insets) -> {
            // 키보드가 열리면 하단 탭 자리를 돌려주고 입력란을 키보드 위에 둡니다.
            int ime = WindowInsetsCompat.Type.ime();
            Insets edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() | ime);
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            host.bottomNavigation.setVisibility(insets.isVisible(ime) ? View.GONE : View.VISIBLE);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 화면에 돌아오면 현재 계정으로 공개 게시글을 다시 읽습니다.
        nicknames.clear();
        posts.setValue(null);
        postRepository.getPosts()
                .addOnSuccessListener(this, posts::setValue)
                .addOnFailureListener(this, error -> {
                    Log.w("CommunityMainActivity", "게시글 조회 실패", error);
                    Toast.makeText(this, R.string.community_posts_load_failed, Toast.LENGTH_SHORT).show();
                });
    }

    // 두 프래그먼트가 같은 목록과 공개 닉네임 조회 결과를 사용합니다.
    LiveData<List<Post>> getPosts() {
        return posts;
    }

    Task<String> getNickname(String authorUid) {
        return nicknames.computeIfAbsent(authorUid, userRepository::getPublicNickname);
    }
}
