package org.fbl.ecims.ui;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;

import org.fbl.ecims.AIConfigActivity;
import org.fbl.ecims.LoginActivity;
import org.fbl.ecims.R;
import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.data.Session;
import org.fbl.ecims.databinding.ViewAssistantBinding;
import org.fbl.ecims.model.AiChatMessage;
import org.fbl.ecims.model.AiChatResponse;
import org.fbl.ecims.model.AiConfig;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.util.Tasks;

import java.util.ArrayList;
import java.util.List;

/**
 * 元件助手对话面板：手机上是独立的 ChatActivity，横屏平板上常驻右侧。
 * 使用 /api/v1/ai/config/ 判断是否已配置，/api/v1/ai/chat/ 发送对话，
 * 历史只发送成功的 user/assistant 回合（最多由 ApiClient 截取最后 20 条）。
 */
public class AssistantView extends LinearLayout {

    private ViewAssistantBinding binding;
    private ChatAdapter adapter;
    private final List<ChatMessage> messages = new ArrayList<>();

    private boolean sending;
    private boolean stateLoading;
    private boolean configLoaded;
    private boolean configured;
    private int componentCount = -1;

    public AssistantView(Context context) {
        super(context);
        init(context);
    }

    public AssistantView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public AssistantView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        setOrientation(VERTICAL);
        binding = ViewAssistantBinding.inflate(LayoutInflater.from(context), this);
        adapter = new ChatAdapter();
        LinearLayoutManager layoutManager = new LinearLayoutManager(context);
        layoutManager.setStackFromEnd(true);
        binding.rvMessages.setLayoutManager(layoutManager);
        binding.rvMessages.setAdapter(adapter);

        binding.btnConfig.setOnClickListener(v -> openConfig());
        binding.btnClose.setOnClickListener(v -> closeHost());
        binding.btnSend.setOnClickListener(v -> sendCurrent());
        binding.etMessage.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendCurrent();
                return true;
            }
            return false;
        });
        binding.chipSuggestionLow.setOnClickListener(v ->
                sendText(getContext().getString(R.string.assistant_suggestion_low)));
        binding.chipSuggestionOut.setOnClickListener(v ->
                sendText(getContext().getString(R.string.assistant_suggestion_out)));
        binding.chipSuggestionBom.setOnClickListener(v ->
                sendText(getContext().getString(R.string.assistant_suggestion_bom)));
        updateEmptyState();
        updateSendState();
        updateStatusText();
    }

    /** 宿主 Activity onResume 时调用，刷新 AI 配置状态与元件总数。 */
    public void onHostResume() {
        refreshState();
    }

    public void setCloseVisible(boolean visible) {
        binding.btnClose.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    public void focusInput() {
        post(() -> {
            if (binding == null) {
                return;
            }
            binding.etMessage.requestFocus();
            InputMethodManager manager = (InputMethodManager) getContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
            if (manager != null) {
                manager.showSoftInput(binding.etMessage, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    // ------------------------------------------------------------------ 状态

    private void refreshState() {
        final Context context = getContext();
        if (context == null || stateLoading) {
            return;
        }
        stateLoading = true;
        final Session session = Session.get(context);
        final ApiClient client = new ApiClient(session.serverUrl(), session.token());
        Tasks.run(() -> {
            AiConfig config = client.aiConfig();
            ComponentQuery query = new ComponentQuery();
            query.page = 1;
            query.pageSize = 1;
            Page<org.fbl.ecims.model.Component> page = client.components(query);
            return new State(config, page == null ? 0 : page.count);
        }, new Tasks.Callback<State>() {
            @Override
            public void onSuccess(State value) {
                stateLoading = false;
                if (binding == null) {
                    return;
                }
                if (value != null) {
                    configLoaded = true;
                    configured = value.config != null && value.config.configured;
                    componentCount = value.total;
                }
                updateStatusText();
            }

            @Override
            public void onError(ApiException error) {
                stateLoading = false;
                if (binding == null) {
                    return;
                }
                if (error != null && error.isUnauthorized()) {
                    handleAuthFailure();
                    return;
                }
                if (componentCount < 0) {
                    binding.tvStatus.setText(R.string.assistant_state_error);
                }
            }
        });
    }

    private void updateStatusText() {
        if (binding == null) {
            return;
        }
        Context context = getContext();
        if (context == null) {
            return;
        }
        if (componentCount < 0) {
            if (configLoaded && !configured) {
                binding.tvStatus.setText(context.getString(
                        R.string.assistant_state_unconfigured, 0));
            } else {
                binding.tvStatus.setText(R.string.assistant_state_loading);
            }
            return;
        }
        if (configLoaded && !configured) {
            binding.tvStatus.setText(context.getString(
                    R.string.assistant_state_unconfigured, componentCount));
        } else {
            binding.tvStatus.setText(context.getString(
                    R.string.assistant_state_configured, componentCount));
        }
    }

    // ------------------------------------------------------------------ 对话

    private void sendCurrent() {
        if (binding == null) {
            return;
        }
        sendText(binding.etMessage.getText() == null
                ? "" : binding.etMessage.getText().toString());
    }

    private void sendText(String raw) {
        if (binding == null || sending) {
            return;
        }
        String message = raw == null ? "" : raw.trim();
        if (message.isEmpty()) {
            binding.etMessage.requestFocus();
            return;
        }
        if (message.length() > 4000) {
            Toast.makeText(getContext(), R.string.assistant_too_long, Toast.LENGTH_SHORT).show();
            return;
        }

        List<AiChatMessage> history = buildHistory();
        ChatMessage userMessage = new ChatMessage(ChatMessage.ROLE_USER, message);
        messages.add(userMessage);
        binding.etMessage.setText("");
        hideWelcome();
        adapter.submit(messages);

        if (configLoaded && !configured) {
            userMessage.error = true;
            messages.add(new ChatMessage(ChatMessage.ROLE_ASSISTANT,
                    getContext().getString(R.string.assistant_not_configured), false, true));
            adapter.submit(messages);
            scrollToBottom();
            return;
        }

        final ChatMessage pending = new ChatMessage(ChatMessage.ROLE_ASSISTANT,
                getContext().getString(R.string.assistant_thinking), true, false);
        messages.add(pending);
        adapter.submit(messages);
        scrollToBottom();

        sending = true;
        updateSendState();
        final Context context = getContext();
        final Session session = Session.get(context);
        final ApiClient client = new ApiClient(session.serverUrl(), session.token());
        Tasks.run(() -> client.aiChat(message, history), new Tasks.Callback<AiChatResponse>() {
            @Override
            public void onSuccess(AiChatResponse value) {
                sending = false;
                updateSendState();
                if (binding == null) {
                    return;
                }
                String answer = value == null || value.answer == null
                        ? "" : value.answer.trim();
                pending.pending = false;
                if (answer.isEmpty()) {
                    pending.error = true;
                    pending.content = getContext().getString(R.string.assistant_empty_answer);
                    userMessage.error = true;
                } else {
                    pending.content = answer;
                }
                adapter.submit(messages);
                scrollToBottom();
            }

            @Override
            public void onError(ApiException error) {
                sending = false;
                updateSendState();
                if (binding == null) {
                    return;
                }
                pending.pending = false;
                pending.error = true;
                userMessage.error = true;
                if (error != null && "ai_not_configured".equals(error.getCode())) {
                    configLoaded = true;
                    configured = false;
                    updateStatusText();
                    pending.content = getContext().getString(R.string.assistant_not_configured);
                } else {
                    String detail = error == null
                            ? getContext().getString(R.string.error_generic)
                            : error.userMessage();
                    pending.content = getContext().getString(
                            R.string.assistant_error_format, detail);
                }
                adapter.submit(messages);
                scrollToBottom();
                if (error != null && error.isUnauthorized()) {
                    handleAuthFailure();
                }
            }
        });
    }

    private List<AiChatMessage> buildHistory() {
        List<AiChatMessage> history = new ArrayList<>();
        for (ChatMessage message : messages) {
            if (message.pending || message.error) {
                continue;
            }
            if (message.content == null || message.content.trim().isEmpty()) {
                continue;
            }
            if (ChatMessage.ROLE_USER.equals(message.role)
                    || ChatMessage.ROLE_ASSISTANT.equals(message.role)) {
                history.add(new AiChatMessage(message.role, message.content.trim()));
            }
        }
        return history;
    }

    private void updateEmptyState() {
        if (binding == null) {
            return;
        }
        boolean empty = messages.isEmpty();
        binding.welcomeContainer.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.suggestionScroll.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    private void hideWelcome() {
        updateEmptyState();
    }

    private void updateSendState() {
        if (binding == null) {
            return;
        }
        binding.btnSend.setEnabled(!sending);
        binding.btnSend.setAlpha(sending ? 0.5f : 1f);
    }

    private void scrollToBottom() {
        if (binding == null) {
            return;
        }
        binding.rvMessages.post(() -> {
            if (binding != null && adapter.getItemCount() > 0) {
                binding.rvMessages.scrollToPosition(adapter.getItemCount() - 1);
            }
        });
    }

    // ------------------------------------------------------------------ 导航 / 会话

    private void openConfig() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        Intent intent = new Intent(context, AIConfigActivity.class);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    private void closeHost() {
        Activity activity = findActivity(getContext());
        if (activity != null) {
            activity.finish();
        }
    }

    private void handleAuthFailure() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        Session.get(context).clearAuth();
        Toast.makeText(context, R.string.session_expired, Toast.LENGTH_LONG).show();
        Intent intent = new Intent(context, LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        context.startActivity(intent);
        Activity activity = findActivity(context);
        if (activity != null) {
            activity.finish();
        }
    }

    private static Activity findActivity(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            if (current instanceof Activity) {
                return (Activity) current;
            }
            current = ((ContextWrapper) current).getBaseContext();
        }
        return null;
    }

    private static final class State {
        final AiConfig config;
        final int total;

        State(AiConfig config, int total) {
            this.config = config;
            this.total = total;
        }
    }
}
