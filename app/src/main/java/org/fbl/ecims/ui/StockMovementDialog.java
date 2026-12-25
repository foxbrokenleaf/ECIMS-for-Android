package org.fbl.ecims.ui;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;

import org.fbl.ecims.R;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.DialogStockMovementBinding;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.StockMovement;
import org.fbl.ecims.model.StockResult;

/**
 * 登记出入库对话框。类型、数量等校验与后端 StockAdjustForm 一致；
 * 提交动作交给宿主 Activity（{@link Host}），保证网络与生命周期在 Activity 侧。
 */
public class StockMovementDialog extends DialogFragment {

    public static final String TAG = "StockMovementDialog";

    private static final String ARG_COMPONENT = "component";
    private static final String ARG_TYPE = "type";
    private static final String ARG_QUANTITY = "quantity";

    public interface Callback {
        void onSuccess(StockResult result);

        void onError(ApiException error);
    }

    public interface Host {
        void submitStockMovement(StockMovement movement, Callback callback);
    }

    private DialogStockMovementBinding binding;
    private Component component;
    private AlertDialog alertDialog;
    private boolean submitting;

    public static StockMovementDialog newInstance(Component component, String type) {
        return newInstance(component, type, null);
    }

    public static StockMovementDialog newInstance(Component component, String type,
                                                  @Nullable Integer initialQuantity) {
        StockMovementDialog dialog = new StockMovementDialog();
        Bundle args = new Bundle();
        args.putString(ARG_COMPONENT, new Gson().toJson(component));
        args.putString(ARG_TYPE, type);
        if (initialQuantity != null) {
            args.putInt(ARG_QUANTITY, initialQuantity);
        }
        dialog.setArguments(args);
        return dialog;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Context context = requireContext();
        binding = DialogStockMovementBinding.inflate(LayoutInflater.from(context));
        component = new Gson().fromJson(requireArguments().getString(ARG_COMPONENT), Component.class);
        String initialType = requireArguments().getString(ARG_TYPE);

        binding.toggleType.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            updateHint();
            if (alertDialog != null) {
                alertDialog.setTitle(getString(R.string.movement_title_format,
                        getString(labelRes(selectedType()))));
            }
        });
        binding.toggleType.check(buttonIdFor(initialType));

        if (component != null) {
            binding.tilQuantity.setSuffixText(component.unitOrEmpty());
            binding.etPrice.setText(component.referencePrice == null ? "" : component.referencePrice);
            binding.etBatch.setText(component.batchNumber == null ? "" : component.batchNumber);
            binding.etLocation.setText(component.storageLocation == null ? "" : component.storageLocation);
        }
        if (requireArguments().containsKey(ARG_QUANTITY)) {
            binding.etQuantity.setText(String.valueOf(requireArguments().getInt(ARG_QUANTITY)));
        }
        updateHint();

        alertDialog = new MaterialAlertDialogBuilder(context)
                .setTitle(getString(R.string.movement_title_format,
                        getString(labelRes(selectedType()))))
                .setView(binding.getRoot())
                .setPositiveButton(R.string.action_submit, null)
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        alertDialog.setOnShowListener(dialog -> {
            Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) {
                positive.setOnClickListener(view -> submit());
            }
        });
        return alertDialog;
    }

    private void updateHint() {
        String type = selectedType();
        boolean adjust = StockMovement.TYPE_ADJUST.equals(type);
        binding.tvHint.setText(adjust ? R.string.movement_hint_adjust : R.string.movement_hint_positive);
        String prefix = null;
        if (StockMovement.TYPE_OUT.equals(type)) {
            prefix = "-";
        } else if (StockMovement.TYPE_IN.equals(type) || StockMovement.TYPE_RETURN.equals(type)) {
            prefix = "+";
        }
        binding.tilQuantity.setPrefixText(prefix);
    }

    private void submit() {
        if (submitting) {
            return;
        }
        hideError();

        String rawQuantity = text(binding.etQuantity);
        Integer quantity = null;
        if (!rawQuantity.isEmpty()) {
            try {
                quantity = Integer.valueOf(rawQuantity);
            } catch (NumberFormatException e) {
                showError(getString(R.string.movement_quantity_invalid));
                return;
            }
        }

        StockMovement movement = new StockMovement(
                selectedType(),
                quantity,
                text(binding.etPrice),
                text(binding.etBatch),
                text(binding.etLocation),
                text(binding.etRemark));
        String error = movement.validate();
        if (error != null) {
            showError(error);
            return;
        }
        if (!(getActivity() instanceof Host)) {
            showError(getString(R.string.error_generic));
            return;
        }
        setSubmitting(true);
        ((Host) getActivity()).submitStockMovement(movement, new Callback() {
            @Override
            public void onSuccess(StockResult result) {
                if (isAdded()) {
                    dismissAllowingStateLoss();
                }
            }

            @Override
            public void onError(ApiException error) {
                if (!isAdded()) {
                    return;
                }
                setSubmitting(false);
                showError(error == null ? getString(R.string.error_generic) : error.userMessage());
            }
        });
    }

    private void setSubmitting(boolean value) {
        submitting = value;
        if (alertDialog == null) {
            return;
        }
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setEnabled(!value);
            positive.setText(value ? R.string.movement_submitting : R.string.action_submit);
        }
        Button negative = alertDialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (negative != null) {
            negative.setEnabled(!value);
        }
    }

    private void showError(String message) {
        binding.tvError.setText(message);
        binding.tvError.setVisibility(View.VISIBLE);
    }

    private void hideError() {
        binding.tvError.setVisibility(View.GONE);
    }

    private String selectedType() {
        int checked = binding.toggleType.getCheckedButtonId();
        if (checked == R.id.btnTypeOut) {
            return StockMovement.TYPE_OUT;
        }
        if (checked == R.id.btnTypeAdjust) {
            return StockMovement.TYPE_ADJUST;
        }
        if (checked == R.id.btnTypeReturn) {
            return StockMovement.TYPE_RETURN;
        }
        return StockMovement.TYPE_IN;
    }

    private static int buttonIdFor(String type) {
        if (StockMovement.TYPE_OUT.equals(type)) {
            return R.id.btnTypeOut;
        }
        if (StockMovement.TYPE_ADJUST.equals(type)) {
            return R.id.btnTypeAdjust;
        }
        if (StockMovement.TYPE_RETURN.equals(type)) {
            return R.id.btnTypeReturn;
        }
        return R.id.btnTypeIn;
    }

    private static int labelRes(String type) {
        if (StockMovement.TYPE_OUT.equals(type)) {
            return R.string.action_out;
        }
        if (StockMovement.TYPE_ADJUST.equals(type)) {
            return R.string.action_adjust;
        }
        if (StockMovement.TYPE_RETURN.equals(type)) {
            return R.string.action_return;
        }
        return R.string.action_in;
    }

    private static String text(android.widget.EditText editText) {
        if (editText.getText() == null) {
            return "";
        }
        return editText.getText().toString().trim();
    }
}
