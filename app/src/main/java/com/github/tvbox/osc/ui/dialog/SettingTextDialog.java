package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.R;

/**
 * 通用设置文本输入弹窗（支持确认保存与一键恢复默认）。
 */
public class SettingTextDialog extends BaseDialog {

    public interface OnSaveListener {
        void onSave(String value);
    }

    public SettingTextDialog(@NonNull Context context,
                             String title,
                             String currentValue,
                             String defaultHint,
                             final OnSaveListener listener) {
        super(context);
        setContentView(R.layout.dialog_danmu_api);
        setCanceledOnTouchOutside(false);

        TextView tvTitle = findViewById(R.id.dialogTitle);
        if (tvTitle != null && !TextUtils.isEmpty(title)) {
            tvTitle.setText(title);
        }

        final EditText input = findViewById(R.id.input);
        input.setText(currentValue == null ? "" : currentValue);
        if (!TextUtils.isEmpty(currentValue)) {
            input.setSelection(currentValue.length());
        }
        input.setHint(defaultHint == null ? "" : defaultHint);

        findViewById(R.id.inputDefault).setOnClickListener(v -> {
            if (listener != null) listener.onSave("");
            dismiss();
        });
        findViewById(R.id.inputSubmit).setOnClickListener(v -> {
            if (listener != null) listener.onSave(input.getText().toString().trim());
            dismiss();
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                if (listener != null) listener.onSave(input.getText().toString().trim());
                dismiss();
                return true;
            }
            return false;
        });
    }
}
