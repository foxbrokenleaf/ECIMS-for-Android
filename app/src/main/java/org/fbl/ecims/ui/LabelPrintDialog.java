package org.fbl.ecims.ui;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;

import org.fbl.ecims.LabelPreviewActivity;
import org.fbl.ecims.R;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.DialogLabelPrintBinding;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.LabelTemplate;
import org.fbl.ecims.model.PrintRequest;
import org.fbl.ecims.model.PrintResult;
import org.fbl.ecims.model.PrinterSet;

import java.util.ArrayList;
import java.util.List;

/**
 * 打印标签对话框：选择模板 / 份数 / 打印机，提交 {@code POST /labels/print/}。
 * 网络请求交给宿主 Activity（{@link Host}），便于复用 BaseActivity 的错误与 401 处理。
 */
public class LabelPrintDialog extends DialogFragment {

    public static final String TAG = "LabelPrintDialog";

    private static final String ARG_COMPONENT = "component";

    public interface Host {
        void requestLabelOptions(OptionsCallback callback);

        void requestLabelPrint(PrintRequest request, PrintCallback callback);
    }

    public interface OptionsCallback {
        void onReady(PrinterSet printers, List<LabelTemplate> templates);

        void onFailed(ApiException error);
    }

    public interface PrintCallback {
        void onSuccess(PrintResult result);

        void onFailed(ApiException error);
    }

    public static final class Options {
        public final PrinterSet printers;
        public final List<LabelTemplate> templates;

        public Options(PrinterSet printers, List<LabelTemplate> templates) {
            this.printers = printers;
            this.templates = templates == null ? new ArrayList<>() : templates;
        }
    }

    private DialogLabelPrintBinding binding;
    private Component component;
    private AlertDialog alertDialog;
    private final List<LabelTemplate> templates = new ArrayList<>();
    private final List<String> printerKeys = new ArrayList<>();
    private LabelTemplate selectedTemplate;
    private String selectedPrinterKey;
    private boolean submitting;
    private boolean ready;

    public static void show(androidx.fragment.app.FragmentManager manager, Component component) {
        if (component == null) {
            return;
        }
        LabelPrintDialog dialog = new LabelPrintDialog();
        Bundle args = new Bundle();
        args.putString(ARG_COMPONENT, new Gson().toJson(component));
        dialog.setArguments(args);
        dialog.show(manager, TAG);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Context context = requireContext();
        binding = DialogLabelPrintBinding.inflate(LayoutInflater.from(context));
        component = new Gson().fromJson(requireArguments().getString(ARG_COMPONENT), Component.class);

        alertDialog = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.label_print_title)
                .setView(binding.getRoot())
                .setPositiveButton(R.string.label_print_submit, null)
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        alertDialog.setOnShowListener(dialog -> {
            Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) {
                positive.setOnClickListener(view -> submit());
            }
            updatePositiveButton();
        });
        binding.btnPreview.setOnClickListener(view -> {
            if (component == null) {
                return;
            }
            startActivity(LabelPreviewActivity.intent(requireContext(), component.id,
                    selectedTemplate == null ? null : selectedTemplate.id));
        });
        setReady(false);
        loadOptions();
        return alertDialog;
    }

    private Host host() {
        return getActivity() instanceof Host ? (Host) getActivity() : null;
    }

    private void loadOptions() {
        Host host = host();
        if (host == null) {
            showError(getString(R.string.error_generic));
            return;
        }
        host.requestLabelOptions(new OptionsCallback() {
            @Override
            public void onReady(PrinterSet printers, List<LabelTemplate> list) {
                if (!isAdded()) {
                    return;
                }
                bindOptions(printers, list);
            }

            @Override
            public void onFailed(ApiException error) {
                if (!isAdded()) {
                    return;
                }
                showError(error == null ? getString(R.string.error_generic) : error.userMessage());
            }
        });
    }

    private void bindOptions(PrinterSet printers, List<LabelTemplate> list) {
        binding.progressBar.setVisibility(View.GONE);
        binding.tvLoading.setVisibility(View.GONE);
        binding.content.setVisibility(View.VISIBLE);

        templates.clear();
        if (list != null) {
            templates.addAll(list);
        }
        if (templates.isEmpty()) {
            showError(getString(R.string.label_no_template));
            return;
        }

        List<String> templateLabels = new ArrayList<>();
        for (LabelTemplate template : templates) {
            String label = template.title();
            if (template.defaultTemplate) {
                templateLabels.add(label + "（默认）");
            } else {
                templateLabels.add(label);
            }
        }
        binding.etTemplate.setAdapter(new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_list_item_1, templateLabels));
        selectedTemplate = templates.get(0);
        for (LabelTemplate template : templates) {
            if (template.defaultTemplate) {
                selectedTemplate = template;
                break;
            }
        }
        binding.etTemplate.setText(selectedTemplate.title(), false);
        binding.etTemplate.setOnItemClickListener((parent, view, position, id) -> {
            selectedTemplate = templates.get(position);
            binding.etCopies.setText(String.valueOf(selectedTemplate.defaultCopies));
        });
        if (selectedTemplate.defaultCopies > 0) {
            binding.etCopies.setText(String.valueOf(selectedTemplate.defaultCopies));
        }

        if (printers == null || !printers.serviceAvailable) {
            String error = printers == null ? "" : (printers.error == null ? "" : printers.error);
            showError(getString(R.string.label_printer_unavailable_format, error));
            return;
        }
        if (printers.printersOrEmpty().isEmpty()) {
            showError(getString(R.string.label_no_printer));
            return;
        }

        List<String> labels = new ArrayList<>();
        printerKeys.clear();
        int defaultIndex = 0;
        for (int index = 0; index < printers.printersOrEmpty().size(); index++) {
            PrinterSet.PrinterInfo printer = printers.printersOrEmpty().get(index);
            labels.add(printer.label());
            printerKeys.add(printer.key);
            if (printer.key != null && printer.key.equals(printers.defaultPrinter)) {
                defaultIndex = index;
            }
        }
        binding.etPrinter.setAdapter(new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_list_item_1, labels));
        selectedPrinterKey = printerKeys.get(defaultIndex);
        binding.etPrinter.setText(labels.get(defaultIndex), false);
        binding.etPrinter.setOnItemClickListener((parent, view, position, id) ->
                selectedPrinterKey = printerKeys.get(position));
        setReady(true);
    }

    private void submit() {
        if (submitting || !ready) {
            return;
        }
        hideError();

        Integer copies = parseCopies();
        if (copies == null || copies < 1 || copies > 100) {
            showError(getString(R.string.label_copy_invalid));
            return;
        }
        if (selectedTemplate == null) {
            showError(getString(R.string.label_no_template));
            return;
        }
        if (component == null) {
            showError(getString(R.string.error_generic));
            return;
        }
        Host host = host();
        if (host == null) {
            showError(getString(R.string.error_generic));
            return;
        }

        final PrintRequest request = new PrintRequest();
        request.componentIds.add(component.id);
        request.templateId = selectedTemplate.id;
        request.copies = copies;
        request.printer = selectedPrinterKey == null ? "" : selectedPrinterKey;
        String error = request.validate();
        if (error != null) {
            showError(error);
            return;
        }

        setSubmitting(true);
        host.requestLabelPrint(request, new PrintCallback() {
            @Override
            public void onSuccess(PrintResult result) {
                if (isAdded()) {
                    dismissAllowingStateLoss();
                }
            }

            @Override
            public void onFailed(ApiException apiError) {
                if (!isAdded()) {
                    return;
                }
                setSubmitting(false);
                showError(apiError == null ? getString(R.string.label_print_failed)
                        : apiError.userMessage());
            }
        });
    }

    private Integer parseCopies() {
        String raw = binding.etCopies.getText() == null
                ? "" : binding.etCopies.getText().toString().trim();
        if (raw.isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void setReady(boolean value) {
        ready = value;
        updatePositiveButton();
    }

    private void setSubmitting(boolean value) {
        submitting = value;
        binding.btnPreview.setEnabled(!value);
        updatePositiveButton();
    }

    private void updatePositiveButton() {
        if (alertDialog == null) {
            return;
        }
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive == null) {
            return;
        }
        positive.setEnabled(ready && !submitting);
        positive.setText(submitting ? R.string.label_print_submitting : R.string.label_print_submit);
    }

    private void showError(String message) {
        binding.tvError.setText(message);
        binding.tvError.setVisibility(View.VISIBLE);
    }

    private void hideError() {
        binding.tvError.setVisibility(View.GONE);
    }
}
