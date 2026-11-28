package wza.Cover.flow;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** 微信式 AI 歌曲问答：流式输出、用户可连续追问。 */
public final class AiChatDialog {

    private final Activity activity;
    private final Track track;
    private final Dialog dialog;
    private final LinearLayout messages;
    private final ScrollView scroll;
    private final EditText input;
    private final Button send;
    private final JSONArray history = new JSONArray();
    private AiRecommendationClient.StreamHandle stream;
    private TextView activeBubble;
    private StringBuilder activeText;
    private boolean busy;

    public AiChatDialog(Activity activity, Track track) {
        this.activity = activity;
        this.track = track;
        this.dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(activity.getColor(R.color.md3_surface));
        background.setCornerRadius(dp(24));
        root.setBackground(background);
        root.setClipToOutline(true);

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(14), dp(12), dp(10));
        LinearLayout titleBlock = new LinearLayout(activity);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(activity);
        title.setText(R.string.ai_chat_title);
        title.setTextColor(activity.getColor(R.color.md3_text_primary));
        title.setTextSize(18f);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        titleBlock.addView(title);
        TextView subtitle = new TextView(activity);
        subtitle.setText((track == null ? "" : track.title)
                + (track == null || track.artist == null ? "" : " · " + track.artist));
        subtitle.setTextColor(activity.getColor(R.color.md3_text_secondary));
        subtitle.setTextSize(12f);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        titleBlock.addView(subtitle);
        header.addView(titleBlock, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(activity);
        close.setText("×");
        close.setTextColor(ThemeColor.resolve(activity));
        close.setTextSize(25f);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        header.addView(close, new LinearLayout.LayoutParams(dp(42), dp(42)));
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        messages = new LinearLayout(activity);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(dp(14), dp(6), dp(14), dp(8));
        scroll.addView(messages, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout inputRow = new LinearLayout(activity);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(12), dp(8), dp(12), dp(12));
        input = new EditText(activity);
        input.setHint(R.string.ai_chat_input_hint);
        input.setTextColor(activity.getColor(R.color.md3_text_primary));
        input.setHintTextColor(activity.getColor(R.color.md3_text_secondary));
        input.setTextSize(14f);
        input.setMaxLines(4);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable inputBg = new GradientDrawable();
        inputBg.setColor(activity.getColor(R.color.md3_surface_high));
        inputBg.setCornerRadius(dp(18));
        input.setBackground(inputBg);
        inputRow.addView(input, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        send = new Button(activity);
        send.setText(R.string.ai_chat_send);
        send.setAllCaps(false);
        send.setTextSize(14f);
        send.setTextColor(activity.getColor(R.color.md3_text_primary));
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(dp(64), dp(42));
        sendParams.leftMargin = dp(8);
        inputRow.addView(send, sendParams);
        root.addView(inputRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.84f));
            window.setGravity(Gravity.BOTTOM);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                if (stream != null) stream.cancel();
                stream = null;
            }
        });

        send.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendQuestion();
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendQuestion();
                    return true;
                }
                return false;
            }
        });
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);

        buildInitialHistory();
        activeBubble = addBubble(activity.getString(R.string.ai_chat_thinking), false);
        activeText = new StringBuilder();
        startStream();
    }

    public void show() {
        dialog.show();
    }

    public void dismiss() {
        dialog.dismiss();
    }

    private void buildInitialHistory() {
        String info = "你是一名严谨的中文音乐知识助手。当前歌曲："
                + (track == null ? "" : track.title) + "；歌手："
                + (track == null ? "" : track.artist) + "；专辑："
                + (track == null || track.album == null ? "" : track.album)
                + "。用自然、简洁的中文回答，像聊天一样；不确定的信息不要编造。";
        addMessage("system", info);
        addMessage("user", "请先用三到五句话简短介绍这首歌，不要使用长列表。之后我会继续问关于这首歌的故事。");
    }

    private void sendQuestion() {
        if (busy) return;
        String text = input.getText().toString().trim();
        if (text.length() == 0) return;
        input.setText("");
        addBubble(text, true);
        addMessage("user", text);
        activeBubble = addBubble("", false);
        activeText = new StringBuilder();
        startStream();
    }

    private void startStream() {
        busy = true;
        send.setEnabled(false);
        input.setEnabled(false);
        final TextView bubble = activeBubble;
        final StringBuilder full = activeText;
        stream = AiRecommendationClient.chatStream(activity, history,
                new AiRecommendationClient.StreamCallback() {
                    @Override
                    public void onDelta(final String text) {
                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (full.length() == 0) bubble.setText("");
                                full.append(text);
                                bubble.setText(full.toString());
                                scrollToBottom();
                            }
                        });
                    }

                    @Override
                    public void onComplete(final String fullText) {
                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                busy = false;
                                send.setEnabled(true);
                                input.setEnabled(true);
                                if (fullText.length() == 0) {
                                    bubble.setText(R.string.ai_chat_thinking);
                                }
                                addMessage("assistant", fullText);
                                scrollToBottom();
                            }
                        });
                    }

                    @Override
                    public void onError(final String error) {
                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                busy = false;
                                send.setEnabled(true);
                                input.setEnabled(true);
                                bubble.setText(activity.getString(R.string.ai_chat_error, error));
                                scrollToBottom();
                            }
                        });
                    }
                },
                PlayerPreferences.getAiApi(activity),
                PlayerPreferences.getAiKey(activity),
                PlayerPreferences.getAiModel(activity));
    }

    private void addMessage(String role, String content) {
        try {
            JSONObject message = new JSONObject();
            message.put("role", role);
            message.put("content", content == null ? "" : content);
            history.put(message);
        } catch (Exception ignored) {
        }
    }

    private TextView addBubble(String text, boolean user) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(user ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(8);

        TextView bubble = new TextView(activity);
        bubble.setText(text);
        bubble.setTextSize(15f);
        bubble.setLineSpacing(dp(2), 1f);
        bubble.setTextIsSelectable(true);
        bubble.setPadding(dp(13), dp(9), dp(13), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(user ? ThemeColor.resolve(activity)
                : activity.getColor(R.color.md3_surface_high));
        bubble.setBackground(bg);
        bubble.setTextColor(user ? Color.WHITE
                : activity.getColor(R.color.md3_text_primary));
        int maxWidth = Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.76f);
        row.addView(bubble, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bubble.setMaxWidth(maxWidth);
        messages.addView(row, rowParams);
        scrollToBottom();
        return bubble;
    }

    private void scrollToBottom() {
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
