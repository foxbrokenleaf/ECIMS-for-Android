package org.fbl.ecims.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.snackbar.Snackbar;

import org.fbl.ecims.LoginActivity;
import org.fbl.ecims.R;
import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.data.Session;

/** 主界面四个标签页的公共逻辑（会话、API、401、Snackbar）。 */
public abstract class BaseFragment extends Fragment {

    protected Session session;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        session = Session.get(requireContext());
    }

    protected ApiClient api() {
        return new ApiClient(session.serverUrl(), session.token());
    }

    protected boolean isAlive() {
        return isAdded() && getActivity() != null
                && !getActivity().isFinishing() && !getActivity().isDestroyed();
    }

    protected boolean handleAuthFailure(ApiException error) {
        if (error == null || !error.isUnauthorized()) {
            return false;
        }
        session.clearAuth();
        if (getContext() != null) {
            Toast.makeText(getContext(), R.string.session_expired, Toast.LENGTH_LONG).show();
        }
        Intent intent = new Intent(requireContext(), LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        if (getActivity() != null) {
            getActivity().finish();
        }
        return true;
    }

    protected void showError(ApiException error, @Nullable Runnable retry) {
        if (error == null || handleAuthFailure(error)) {
            return;
        }
        showMessage(error.userMessage(),
                retry == null ? null : getString(R.string.action_retry), retry);
    }

    protected void showMessage(String message, @Nullable String actionText,
                               @Nullable Runnable action) {
        View anchor = getView();
        if (anchor == null || !isAlive()) {
            return;
        }
        Snackbar bar = Snackbar.make(anchor, message, Snackbar.LENGTH_LONG);
        if (actionText != null && action != null) {
            bar.setAction(actionText, view -> action.run());
        }
        bar.show();
    }

    protected void toast(String message) {
        if (!isAlive() || getContext() == null) {
            return;
        }
        Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
    }

    /** 标签页被切到前台时调用，默认不做任何事。 */
    public void onShown() {
    }
}
