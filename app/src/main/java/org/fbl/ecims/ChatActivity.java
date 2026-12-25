package org.fbl.ecims;

import android.os.Bundle;

import androidx.annotation.Nullable;

import org.fbl.ecims.databinding.ActivityChatBinding;

/** 对话助手独立页（手机）；横屏平板使用 MainActivity 右侧常驻面板。 */
public class ChatActivity extends BaseActivity {

    private ActivityChatBinding binding;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivityChatBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), true);
        binding.assistantView.setCloseVisible(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (binding != null) {
            binding.assistantView.onHostResume();
        }
    }
}
