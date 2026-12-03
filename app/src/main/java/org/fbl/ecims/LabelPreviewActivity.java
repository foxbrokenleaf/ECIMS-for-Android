package org.fbl.ecims;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.Nullable;

import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.databinding.ActivityLabelPreviewBinding;
import org.fbl.ecims.model.LabelPreview;
import org.fbl.ecims.util.Format;
import org.fbl.ecims.util.Tasks;

/** 标签预览：调用 {@code /components/{id}/label-preview/}，按真实版面绘制。 */
public class LabelPreviewActivity extends BaseActivity {

    private static final String EXTRA_COMPONENT_ID = "component_id";
    private static final String EXTRA_TEMPLATE_ID = "template_id";

    private ActivityLabelPreviewBinding binding;

    public static Intent intent(Context context, long componentId, @Nullable Long templateId) {
        Intent intent = new Intent(context, LabelPreviewActivity.class);
        intent.putExtra(EXTRA_COMPONENT_ID, componentId);
        if (templateId != null) {
            intent.putExtra(EXTRA_TEMPLATE_ID, templateId.longValue());
        }
        return intent;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!session.isLoggedIn()) {
            goToLogin();
            return;
        }
        binding = ActivityLabelPreviewBinding.inflate(getLayoutInflater());
        enableEdgeToEdge();
        setContentView(binding.getRoot());
        applyInsets(binding.getRoot(), false);
        binding.toolbar.setNavigationOnClickListener(view -> finish());

        final long componentId = getIntent().getLongExtra(EXTRA_COMPONENT_ID, 0L);
        Long templateId = getIntent().hasExtra(EXTRA_TEMPLATE_ID)
                ? getIntent().getLongExtra(EXTRA_TEMPLATE_ID, 0L) : null;
        if (componentId <= 0) {
            toast(getString(R.string.error_generic));
            finish();
            return;
        }
        loadPreview(componentId, templateId);
    }

    private void loadPreview(long componentId, final Long templateId) {
        binding.progressBar.setVisibility(View.VISIBLE);
        binding.content.setVisibility(View.GONE);
        Tasks.run(() -> api().labelPreview(componentId, templateId),
                new Tasks.Callback<LabelPreview>() {
                    @Override
                    public void onSuccess(LabelPreview value) {
                        if (!isAlive()) {
                            return;
                        }
                        binding.progressBar.setVisibility(View.GONE);
                        if (value == null || value.layout == null) {
                            toast(getString(R.string.label_preview_empty));
                            finish();
                            return;
                        }
                        render(value);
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
                        showError(error, () -> loadPreview(componentId, templateId));
                    }
                });
    }

    private void render(LabelPreview preview) {
        binding.content.setVisibility(View.VISIBLE);
        binding.tvComponentName.setText(preview.component == null
                ? "" : Format.text(preview.component.name));

        if (preview.template == null) {
            binding.tvTemplate.setVisibility(View.GONE);
        } else {
            binding.tvTemplate.setVisibility(View.VISIBLE);
            binding.tvTemplate.setText(getString(R.string.label_preview_subtitle_format,
                    preview.template.title()));
        }

        if (preview.layout.qr == null || preview.layout.qr.content == null) {
            binding.tvQr.setVisibility(View.GONE);
        } else {
            binding.tvQr.setVisibility(View.VISIBLE);
            binding.tvQr.setText(getString(R.string.label_qr_format, preview.layout.qr.content));
        }
        binding.previewView.setPreview(preview);
    }
}
