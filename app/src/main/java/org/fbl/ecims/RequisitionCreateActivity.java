package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;

import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityRequisitionCreateBinding;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.Requisition;
import org.fbl.ecims.model.RequisitionDraft;
import org.fbl.ecims.model.RequisitionPage;
import org.fbl.ecims.ui.RequisitionComponentPicker;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.Tasks;

import java.util.ArrayList;
import java.util.List;

/**
 * 新建申请单：
 * <ul>
 *   <li>入库：库内元件（可选）/ 自定义名称二选一 + 数量 + 理由；</li>
 *   <li>使用：库内元件（必填）+ 数量 + 用途；</li>
 *   <li>报损：选择已通过的使用申请（必填）+ 理由，数量取自该申请。</li>
 * </ul>
 */
public class RequisitionCreateActivity extends BaseActivity
        implements RequisitionComponentPicker.Host {

    private static final String EXTRA_KIND = "extra_kind";
    private static final String STATE_COMPONENT = "state_component";
    private static final String STATE_OUTBOUND = "state_outbound";
    private static final int OUTBOUND_PAGE_SIZE = 50;

    private final Gson gson = new Gson();

    private ActivityRequisitionCreateBinding binding;
    private String kind = Requisition.KIND_INBOUND;
    private Component selectedComponent;
    private Requisition selectedOutbound;

    private boolean submitting;
    private boolean loadingOutbound;

    public static Intent intent(Context context, String kind) {
        Intent intent = new Intent(context, RequisitionCreateActivity.class);
        intent.putExtra(EXTRA_KIND, normalizeKind(kind));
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

        binding = ActivityRequisitionCreateBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);

        binding.toolbar.setNavigationOnClickListener(view -> finish());
        setupInputs();
        restoreSelections(savedInstanceState);
        renderKind();
        updateComponentUi();
        updateOutboundUi();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (selectedComponent != null) {
            outState.putString(STATE_COMPONENT, gson.toJson(selectedComponent));
        }
        if (selectedOutbound != null) {
            outState.putString(STATE_OUTBOUND, gson.toJson(selectedOutbound));
        }
    }

    // ------------------------------------------------------------------ 初始化

    private void setupInputs() {
        binding.btnPickComponent.setOnClickListener(view -> openComponentPicker());
        binding.etComponent.setOnClickListener(view -> openComponentPicker());
        binding.btnClearComponent.setOnClickListener(view -> clearComponent());
        binding.btnPickOutbound.setOnClickListener(view -> pickOutbound());
        binding.etRelatedOutbound.setOnClickListener(view -> pickOutbound());
        binding.btnSubmit.setOnClickListener(view -> submit());

        binding.etCustomName.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                // 库内元件与自定义名称二选一：填了自定义名称就清掉已选元件
                if (binding == null || selectedComponent == null) {
                    return;
                }
                String value = s == null ? "" : s.toString().trim();
                if (value.isEmpty()) {
                    return;
                }
                selectedComponent = null;
                updateComponentUi();
                binding.tilComponent.setHelperText(
                        getString(R.string.req_component_cleared_hint));
            }
        });
    }

    private void restoreSelections(@Nullable Bundle state) {
        if (state == null) {
            return;
        }
        selectedComponent = parseJson(state.getString(STATE_COMPONENT), Component.class);
        selectedOutbound = parseJson(state.getString(STATE_OUTBOUND), Requisition.class);
    }

    @Nullable
    private <T> T parseJson(@Nullable String json, Class<T> type) {
        if (json == null) {
            return null;
        }
        try {
            return gson.fromJson(json, type);
        } catch (JsonSyntaxException e) {
            return null;
        }
    }

    private void renderKind() {
        boolean inbound = Requisition.KIND_INBOUND.equals(kind);
        boolean outbound = Requisition.KIND_OUTBOUND.equals(kind);
        boolean damage = Requisition.KIND_DAMAGE.equals(kind);

        binding.toolbar.setTitle(getString(R.string.req_create_title_format,
                getString(kindLabelRes(kind))));
        binding.tvFormHint.setText(inbound
                ? R.string.req_form_hint_inbound
                : outbound ? R.string.req_form_hint_outbound : R.string.req_form_hint_damage);

        binding.rowComponent.setVisibility(damage ? View.GONE : View.VISIBLE);
        binding.tilComponent.setHint(inbound
                ? R.string.req_component_optional : R.string.req_component_required);
        binding.tilCustomName.setVisibility(inbound ? View.VISIBLE : View.GONE);
        binding.tilCustomModel.setVisibility(inbound ? View.VISIBLE : View.GONE);
        binding.tilQuantity.setVisibility(damage ? View.GONE : View.VISIBLE);
        binding.rowOutbound.setVisibility(damage ? View.VISIBLE : View.GONE);
        binding.tilReason.setVisibility(outbound ? View.GONE : View.VISIBLE);
        binding.tilPurpose.setVisibility(outbound ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------------ 元件选择

    private void openComponentPicker() {
        if (submitting) {
            return;
        }
        if (getSupportFragmentManager().findFragmentByTag(RequisitionComponentPicker.TAG) != null) {
            return;
        }
        RequisitionComponentPicker.newInstance()
                .show(getSupportFragmentManager(), RequisitionComponentPicker.TAG);
    }

    @Override
    public ApiClient pickerApi() {
        return api();
    }

    @Override
    public void onComponentPicked(Component component) {
        if (!isAlive() || component == null) {
            return;
        }
        selectedComponent = component;
        // 二选一：选了库内元件就清空自定义名称
        binding.etCustomName.setText("");
        binding.etCustomModel.setText("");
        updateComponentUi();
    }

    @Override
    public void onPickerError(ApiException error) {
        showError(error, null);
    }

    private void clearComponent() {
        selectedComponent = null;
        updateComponentUi();
    }

    private void updateComponentUi() {
        if (selectedComponent == null) {
            binding.etComponent.setText("");
            binding.btnClearComponent.setVisibility(View.GONE);
            binding.tilComponent.setHelperText(null);
            return;
        }
        binding.etComponent.setText(componentLabel(selectedComponent));
        binding.btnClearComponent.setVisibility(View.VISIBLE);
        if (Requisition.KIND_OUTBOUND.equals(kind)) {
            binding.tilComponent.setHelperText(getString(R.string.req_stock_helper_format,
                    selectedComponent.stockQuantity, selectedComponent.unitOrEmpty()));
        } else {
            binding.tilComponent.setHelperText(null);
        }
    }

    private static String componentLabel(Component component) {
        if (component == null) {
            return "";
        }
        String name = component.name == null ? "" : component.name.trim();
        String model = component.modelNumber == null ? "" : component.modelNumber.trim();
        if (model.isEmpty()) {
            return name;
        }
        return name.isEmpty() ? model : name + " · " + model;
    }

    // ------------------------------------------------------------------ 使用申请选择（报损）

    private void pickOutbound() {
        if (loadingOutbound || submitting) {
            return;
        }
        loadingOutbound = true;
        binding.btnPickOutbound.setEnabled(false);
        binding.btnPickOutbound.setText(R.string.req_loading);
        Tasks.run(() -> api().requisitions(Requisition.KIND_OUTBOUND,
                        Requisition.STATUS_APPROVED, 1, OUTBOUND_PAGE_SIZE),
                new Tasks.Callback<RequisitionPage>() {
                    @Override
                    public void onSuccess(RequisitionPage result) {
                        if (!isAlive()) {
                            return;
                        }
                        finishOutboundLoad();
                        List<Requisition> list = result == null
                                ? new ArrayList<>() : result.resultsOrEmpty();
                        if (list.isEmpty()) {
                            toast(getString(R.string.req_no_approved_outbound));
                            return;
                        }
                        showOutboundChooser(list);
                    }

                    @Override
                    public void onError(ApiException error) {
                        if (!isAlive()) {
                            return;
                        }
                        finishOutboundLoad();
                        if (handleAuthFailure(error)) {
                            return;
                        }
                        showError(error, () -> pickOutbound());
                    }
                });
    }

    private void finishOutboundLoad() {
        loadingOutbound = false;
        binding.btnPickOutbound.setEnabled(!submitting);
        binding.btnPickOutbound.setText(R.string.req_action_pick_outbound);
    }

    private void showOutboundChooser(final List<Requisition> applications) {
        final List<String> labels = new ArrayList<>();
        int checked = -1;
        for (int index = 0; index < applications.size(); index++) {
            Requisition item = applications.get(index);
            labels.add(getString(R.string.req_outbound_option_format,
                    Format.text(item.number()),
                    Format.text(item.componentLabel()),
                    item.quantity));
            if (selectedOutbound != null && selectedOutbound.id == item.id) {
                checked = index;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.req_related_outbound_hint)
                .setSingleChoiceItems(labels.toArray(new String[0]), checked,
                        (dialog, which) -> {
                            selectedOutbound = applications.get(which);
                            updateOutboundUi();
                            dialog.dismiss();
                        })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void updateOutboundUi() {
        if (selectedOutbound == null) {
            binding.etRelatedOutbound.setText("");
            binding.tilRelatedOutbound.setHelperText(null);
            return;
        }
        binding.etRelatedOutbound.setText(Format.text(selectedOutbound.number()));
        binding.tilRelatedOutbound.setHelperText(getString(R.string.req_outbound_helper_format,
                Format.text(selectedOutbound.componentLabel()), selectedOutbound.quantity));
    }

    // ------------------------------------------------------------------ 提交

    private void submit() {
        if (submitting) {
            return;
        }
        hideFormError();

        boolean damage = Requisition.KIND_DAMAGE.equals(kind);
        RequisitionDraft draft = new RequisitionDraft();
        if (damage) {
            if (selectedOutbound != null) {
                draft.relatedOutboundId = selectedOutbound.id;
            }
            draft.reason = textOf(binding.etReason);
        } else if (Requisition.KIND_OUTBOUND.equals(kind)) {
            if (selectedComponent != null) {
                draft.componentId = selectedComponent.id;
            }
            draft.purpose = textOf(binding.etPurpose);
        } else {
            if (selectedComponent != null) {
                draft.componentId = selectedComponent.id;
            }
            draft.customName = textOf(binding.etCustomName);
            draft.customModel = textOf(binding.etCustomModel);
            draft.reason = textOf(binding.etReason);
        }

        if (!damage) {
            String rawQuantity = textOf(binding.etQuantity);
            if (!rawQuantity.isEmpty()) {
                try {
                    draft.quantity = Integer.valueOf(rawQuantity);
                } catch (NumberFormatException e) {
                    showFormError(getString(R.string.req_quantity_invalid));
                    return;
                }
            }
        }

        String error = draft.validate(kind);
        if (error != null) {
            showFormError(error);
            return;
        }

        setSubmitting(true);
        final String kindNow = kind;
        Tasks.run(() -> api().createRequisition(kindNow, draft),
                new Tasks.Callback<Requisition>() {
                    @Override
                    public void onSuccess(Requisition value) {
                        if (!isAlive()) {
                            return;
                        }
                        setSubmitting(false);
                        setResult(RESULT_OK);
                        toast(getString(R.string.req_create_success));
                        finish();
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
                        showFormError(error.userMessage());
                        showError(error, null);
                    }
                });
    }

    private void setSubmitting(boolean value) {
        submitting = value;
        binding.btnSubmit.setEnabled(!value);
        binding.btnSubmit.setText(value ? R.string.req_submitting : R.string.req_action_submit);
        binding.btnPickComponent.setEnabled(!value);
        binding.btnClearComponent.setEnabled(!value);
        binding.btnPickOutbound.setEnabled(!value && !loadingOutbound);
    }

    private void showFormError(String message) {
        binding.tvError.setText(message);
        binding.tvError.setVisibility(View.VISIBLE);
    }

    private void hideFormError() {
        binding.tvError.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ 工具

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
