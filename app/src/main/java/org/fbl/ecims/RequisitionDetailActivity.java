package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityRequisitionDetailBinding;
import org.fbl.ecims.databinding.DialogRequisitionNoteBinding;
import org.fbl.ecims.databinding.ItemMetaRowBinding;
import org.fbl.ecims.model.Requisition;
import org.fbl.ecims.model.User;
import org.fbl.ecims.ui.RequisitionAdapter;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.Tasks;

/**
 * 申请单详情：基本信息、审批信息与操作（申请人取消、审批人通过/驳回）。
 */
public class RequisitionDetailActivity extends BaseActivity {

    private static final String EXTRA_KIND = "extra_kind";
    private static final String EXTRA_ID = "extra_id";

    private ActivityRequisitionDetailBinding binding;
    private Requisition apply;
    private String kind = Requisition.KIND_INBOUND;
    private long requisitionId;
    private boolean submitting;

    public static Intent intent(Context context, String kind, long requisitionId) {
        Intent intent = new Intent(context, RequisitionDetailActivity.class);
        intent.putExtra(EXTRA_KIND, normalizeKind(kind));
        intent.putExtra(EXTRA_ID, requisitionId);
        return intent;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        kind = normalizeKind(getIntent().getStringExtra(EXTRA_KIND));
        requisitionId = getIntent().getLongExtra(EXTRA_ID, 0L);

        binding = ActivityRequisitionDetailBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        binding.toolbar.setNavigationOnClickListener(view -> finish());
        binding.btnRetry.setOnClickListener(view -> load());
        binding.btnCancelApply.setOnClickListener(view -> confirmCancel());
        binding.btnApprove.setOnClickListener(view -> showReviewDialog(true));
        binding.btnReject.setOnClickListener(view -> showReviewDialog(false));

        if (requisitionId <= 0) {
            showLoadError(getString(R.string.error_generic));
            return;
        }
        load();
    }

    // ------------------------------------------------------------------ 加载

    private void load() {
        if (apply == null) {
            binding.progressBar.setVisibility(View.VISIBLE);
        }
        binding.errorView.setVisibility(View.GONE);
        Tasks.run(() -> api().requisition(kind, requisitionId),
                new Tasks.Callback<Requisition>() {
                    @Override
                    public void onSuccess(Requisition value) {
                        if (!isAlive()) {
                            return;
                        }
                        binding.progressBar.setVisibility(View.GONE);
                        if (value == null) {
                            showLoadError(getString(R.string.error_generic));
                            return;
                        }
                        apply = value;
                        render();
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        binding.progressBar.setVisibility(View.GONE);
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        if (apply == null) {
                            showLoadError(error.userMessage());
                        }
                        showError(error, () -> load());
                    }
                });
    }

    private void showLoadError(String message) {
        binding.progressBar.setVisibility(View.GONE);
        binding.scrollView.setVisibility(View.GONE);
        binding.errorView.setVisibility(View.VISIBLE);
        binding.tvErrorHint.setText(message);
    }

    // ------------------------------------------------------------------ 渲染

    private void render() {
        if (apply == null) {
            return;
        }
        binding.progressBar.setVisibility(View.GONE);
        binding.errorView.setVisibility(View.GONE);
        binding.scrollView.setVisibility(View.VISIBLE);

        binding.tvNumber.setText(Format.text(apply.number()));

        String currentKind = hasText(apply.kind) ? apply.kind : kind;
        binding.chipKind.setText(getString(kindLabelRes(currentKind)));
        binding.chipStatus.setText(apply.statusLabel());
        binding.chipStatus.setTextColor(RequisitionAdapter.statusColor(this, apply.status));

        LinearLayout container = binding.containerDetail;
        container.removeAllViews();
        addRow(container, getString(R.string.req_field_number), apply.number());
        addRow(container, getString(R.string.req_field_kind), getString(kindLabelRes(currentKind)));
        addRow(container, getString(R.string.req_field_status), apply.statusLabel());
        addRow(container, getString(R.string.req_field_applicant), apply.applicant);
        addRow(container, getString(R.string.req_field_component), apply.componentLabel());
        addRow(container, getString(R.string.req_field_quantity), String.valueOf(apply.quantity));
        if (Requisition.KIND_OUTBOUND.equals(currentKind)) {
            addRow(container, getString(R.string.req_field_purpose), apply.purpose);
        } else {
            addRow(container, getString(R.string.req_field_reason), apply.reason);
        }
        if (apply.relatedOutbound != null) {
            addRow(container, getString(R.string.req_field_related_outbound),
                    apply.relatedOutbound.applyNo);
        }
        addRow(container, getString(R.string.req_field_reviewer), apply.reviewer);
        addRow(container, getString(R.string.req_field_review_note), apply.reviewNote);
        addRow(container, getString(R.string.req_field_created), Format.dateTime(apply.createdAt));
        addRow(container, getString(R.string.req_field_reviewed), Format.dateTime(apply.reviewedAt));

        renderActions();
    }

    private void renderActions() {
        User user = session.user();
        boolean pending = apply != null && apply.pending();
        boolean canCancel = pending && isOwnApplication(user);
        boolean canReview = pending && user != null && (user.staff || user.superuser);

        binding.btnCancelApply.setVisibility(canCancel ? View.VISIBLE : View.GONE);
        binding.rowReview.setVisibility(canReview ? View.VISIBLE : View.GONE);
        binding.btnApprove.setVisibility(canReview ? View.VISIBLE : View.GONE);
        binding.btnReject.setVisibility(canReview ? View.VISIBLE : View.GONE);
        binding.cardActions.setVisibility(canCancel || canReview ? View.VISIBLE : View.GONE);
    }

    private boolean isOwnApplication(@Nullable User user) {
        if (apply == null || user == null || !hasText(user.username) || !hasText(apply.applicant)) {
            return false;
        }
        return apply.applicant.trim().equals(user.username.trim());
    }

    private void addRow(LinearLayout container, String label, String value) {
        if (!hasText(label) || !hasText(value)) {
            return;
        }
        ItemMetaRowBinding row = ItemMetaRowBinding.inflate(getLayoutInflater(), container, false);
        row.tvLabel.setText(label.trim());
        row.tvValue.setText(value.trim());
        container.addView(row.getRoot());
    }

    // ------------------------------------------------------------------ 取消

    private void confirmCancel() {
        if (apply == null || submitting) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.req_cancel_title)
                .setMessage(R.string.req_cancel_message)
                .setPositiveButton(R.string.req_action_cancel_apply,
                        (dialog, which) -> cancelApply())
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void cancelApply() {
        if (submitting || apply == null) {
            return;
        }
        setSubmitting(true);
        final String kindNow = kind;
        final long idNow = currentId();
        Tasks.run(() -> api().cancelRequisition(kindNow, idNow),
                new Tasks.Callback<Requisition>() {
                    @Override
                    public void onSuccess(Requisition value) {
                        if (!isAlive()) {
                            return;
                        }
                        setSubmitting(false);
                        setResult(RESULT_OK);
                        if (value == null) {
                            load();
                        } else {
                            apply = value;
                            render();
                        }
                        showMessage(getString(R.string.req_cancel_success), null, null);
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        setSubmitting(false);
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        showError(error, () -> load());
                    }
                });
    }

    // ------------------------------------------------------------------ 审批

    private void showReviewDialog(final boolean approve) {
        if (apply == null || submitting) {
            return;
        }
        final DialogRequisitionNoteBinding dialogBinding =
                DialogRequisitionNoteBinding.inflate(getLayoutInflater());
        new MaterialAlertDialogBuilder(this)
                .setTitle(approve
                        ? R.string.req_review_approve_title
                        : R.string.req_review_reject_title)
                .setView(dialogBinding.getRoot())
                .setPositiveButton(approve
                                ? R.string.req_review_approve_confirm
                                : R.string.req_review_reject_confirm,
                        (dialog, which) -> review(approve, textOf(dialogBinding.etNote)))
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void review(final boolean approve, final String note) {
        if (submitting || apply == null) {
            return;
        }
        setSubmitting(true);
        final String kindNow = kind;
        final long idNow = currentId();
        Tasks.run(() -> api().reviewRequisition(kindNow, idNow, approve, note),
                new Tasks.Callback<Requisition>() {
                    @Override
                    public void onSuccess(Requisition value) {
                        if (!isAlive()) {
                            return;
                        }
                        setSubmitting(false);
                        setResult(RESULT_OK);
                        if (value == null) {
                            load();
                        } else {
                            apply = value;
                            render();
                        }
                        showMessage(getString(R.string.req_review_success), null, null);
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        setSubmitting(false);
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        showError(error, () -> load());
                    }
                });
    }

    // ------------------------------------------------------------------ 工具

    private void setSubmitting(boolean value) {
        submitting = value;
        binding.btnCancelApply.setEnabled(!value);
        binding.btnApprove.setEnabled(!value);
        binding.btnReject.setEnabled(!value);
    }

    private long currentId() {
        return apply != null && apply.id > 0 ? apply.id : requisitionId;
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String textOf(EditText editText) {
        return editText.getText() == null ? "" : editText.getText().toString().trim();
    }

    private static int kindLabelRes(String kind) {
        if (Requisition.KIND_OUTBOUND.equals(kind)) {
            return R.string.req_kind_outbound;
        }
        if (Requisition.KIND_DAMAGE.equals(kind)) {
            return R.string.req_kind_damage;
        }
        return R.string.req_kind_inbound;
    }

    private static String normalizeKind(String kind) {
        if (Requisition.KIND_OUTBOUND.equals(kind)) {
            return Requisition.KIND_OUTBOUND;
        }
        if (Requisition.KIND_DAMAGE.equals(kind)) {
            return Requisition.KIND_DAMAGE;
        }
        return Requisition.KIND_INBOUND;
    }
}
