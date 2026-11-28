package com.github.tvbox.osc.ui.tv.widget;

import android.content.Context;
import android.graphics.Color;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.AttrRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseMultiItemQuickAdapter;
import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.chad.library.adapter.base.entity.MultiItemEntity;
import com.github.tvbox.osc.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * 搜索虚拟键盘：支持全键盘（A-Z + 0-9）与 T9 九宫格切换。
 */
public class SearchKeyboard extends FrameLayout {
    private RecyclerView mRecyclerView;
    private TextView btnKeyboardMode;
    private LinearLayout t9CandidateBar;
    private KeyboardAdapter adapter;
    private boolean t9Mode = false;

    private final List<String> fullKeys = Arrays.asList(
            "远程搜索", "删除",
            "A", "B", "C", "D", "E", "F",
            "G", "H", "I", "J", "K", "L",
            "M", "N", "O", "P", "Q", "R",
            "S", "T", "U", "V", "W", "X",
            "Y", "Z", "1", "2", "3", "4",
            "5", "6", "7", "8", "9", "0"
    );

    private final List<String> t9Keys = Arrays.asList(
            "远程搜索", "删除",
            "1", "2 ABC", "3 DEF",
            "4 GHI", "5 JKL", "6 MNO",
            "7 PQRS", "8 TUV", "9 WXYZ",
            "0"
    );

    private final List<Keyboard> keyboardList = new ArrayList<>();
    private OnSearchKeyListener searchKeyListener;
    private final OnFocusChangeListener focusChangeListener = new OnFocusChangeListener() {
        @Override
        public void onFocusChange(View itemView, boolean hasFocus) {
            if (null != itemView && itemView != mRecyclerView) {
                itemView.setSelected(hasFocus);
            }
        }
    };

    public SearchKeyboard(@NonNull Context context) {
        this(context, null);
    }

    public SearchKeyboard(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SearchKeyboard(@NonNull Context context, @Nullable AttributeSet attrs, @AttrRes int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initView();
    }

    private void initView() {
        View view = LayoutInflater.from(getContext()).inflate(R.layout.layout_keyborad, this);
        btnKeyboardMode = view.findViewById(R.id.btnKeyboardMode);
        t9CandidateBar = view.findViewById(R.id.t9CandidateBar);
        mRecyclerView = view.findViewById(R.id.mRecyclerView);

        GridLayoutManager manager = new GridLayoutManager(getContext(), 6);
        mRecyclerView.setLayoutManager(manager);
        mRecyclerView.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View child) {
                if (child.isFocusable() && null == child.getOnFocusChangeListener()) {
                    child.setOnFocusChangeListener(focusChangeListener);
                }
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View view) {
            }
        });

        adapter = new KeyboardAdapter(keyboardList);
        mRecyclerView.setAdapter(adapter);
        adapter.setSpanSizeLookup(new BaseQuickAdapter.SpanSizeLookup() {
            @Override
            public int getSpanSize(GridLayoutManager gridLayoutManager, int position) {
                if (position == 0 || position == 1) return 3;
                if (t9Mode) return position == keyboardList.size() - 1 ? 6 : 2;
                return 1;
            }
        });

        adapter.setOnItemClickListener(new BaseQuickAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(BaseQuickAdapter adapter, View view, int position) {
                Keyboard keyboard = (Keyboard) adapter.getItem(position);
                if (keyboard == null) return;
                if (position <= 1) {
                    hideT9Candidates();
                    if (searchKeyListener != null) {
                        searchKeyListener.onSearchKey(position, keyboard.getKey());
                    }
                    return;
                }
                if (t9Mode) {
                    handleT9KeyClick(keyboard.getKey(), view);
                } else if (searchKeyListener != null) {
                    searchKeyListener.onSearchKey(position, keyboard.getKey());
                }
            }
        });

        btnKeyboardMode.setOnClickListener(v -> {
            t9Mode = !t9Mode;
            btnKeyboardMode.setText(t9Mode ? "切换为 全键盘" : "切换为 T9 九键");
            hideT9Candidates();
            rebuildKeys();
        });

        rebuildKeys();
    }

    private void rebuildKeys() {
        keyboardList.clear();
        List<String> src = t9Mode ? t9Keys : fullKeys;
        for (String k : src) {
            keyboardList.add(new Keyboard(1, k));
        }
        adapter.notifyDataSetChanged();
    }

    private void handleT9KeyClick(String keyLabel, final View sourceView) {
        String compact = keyLabel.replace(" ", "");
        if (compact.length() <= 1) {
            hideT9Candidates();
            if (searchKeyListener != null) {
                searchKeyListener.onSearchKey(2, compact);
            }
            return;
        }
        // 把字母排在前面、数字排在最后，方便遥控器一按即可确认字母
        List<String> options = new ArrayList<>();
        for (int i = 1; i < compact.length(); i++) {
            options.add(String.valueOf(compact.charAt(i)));
        }
        options.add(String.valueOf(compact.charAt(0)));

        t9CandidateBar.removeAllViews();
        int btnHeight = AutoSizeUtils.mm2px(getContext(), 36);
        int gap = AutoSizeUtils.mm2px(getContext(), 4);
        View firstFocus = null;
        for (int i = 0; i < options.size(); i++) {
            final String ch = options.get(i);
            TextView btn = new TextView(getContext());
            btn.setText(ch);
            btn.setTextColor(Color.WHITE);
            btn.setTextSize(15f);
            btn.setGravity(Gravity.CENTER);
            btn.setBackgroundResource(R.drawable.shape_user_focus);
            btn.setFocusable(true);
            btn.setClickable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, btnHeight, 1f);
            if (i < options.size() - 1) lp.rightMargin = gap;
            btn.setLayoutParams(lp);
            btn.setOnClickListener(v -> {
                if (searchKeyListener != null) {
                    searchKeyListener.onSearchKey(2, ch);
                }
                hideT9Candidates();
                if (sourceView != null) sourceView.requestFocus();
            });
            t9CandidateBar.addView(btn);
            if (i == 0) firstFocus = btn;
        }
        t9CandidateBar.setVisibility(View.VISIBLE);
        if (firstFocus != null) {
            firstFocus.requestFocus();
        }
    }

    private void hideT9Candidates() {
        if (t9CandidateBar != null) {
            t9CandidateBar.setVisibility(View.GONE);
            t9CandidateBar.removeAllViews();
        }
    }

    static class Keyboard implements MultiItemEntity {
        private int itemType;
        private String key;

        private Keyboard(int itemType, String key) {
            this.itemType = itemType;
            this.key = key;
        }

        @Override
        public int getItemType() {
            return itemType;
        }

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }
    }

    private static class KeyboardAdapter extends BaseMultiItemQuickAdapter<Keyboard, BaseViewHolder> {

        private KeyboardAdapter(List<Keyboard> data) {
            super(data);
            addItemType(1, R.layout.item_keyboard);
        }

        @Override
        protected void convert(BaseViewHolder helper, Keyboard item) {
            if (helper.getItemViewType() == 1) {
                helper.setText(R.id.keyName, item.key);
            }
        }
    }

    public void setOnSearchKeyListener(OnSearchKeyListener listener) {
        searchKeyListener = listener;
    }

    public interface OnSearchKeyListener {
        void onSearchKey(int pos, String key);
    }
}
