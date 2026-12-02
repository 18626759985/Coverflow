package wza.Cover.flow;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;

/**
 * 「歌词」二级界面：模糊开关、文字大小、全屏字号百分比、模糊度、延迟校准、
 * 单行原文/译文、居中/靠左对齐与逐字动画效果。
 */
public class LyricsSettingsActivity extends ThemedActivity implements View.OnClickListener {

    /** 歌词文字大小：SeekBar 的刻度就是「sp - 最小值」，右侧显示当前字号。 */
    private SeekBar sizeSeek;
    private TextView sizeValue;
    private TextView preview;
    private SeekBar delaySeek;
    private TextView delayValue;
    private SeekBar fullScreenSizeSeek;
    private TextView fullScreenSizeValue;
    private SeekBar blurStrengthSeek;
    private TextView blurStrengthValue;
    private SeekBar weightSeek;
    private TextView weightValue;
    private SeekBar fullScreenWeightSeek;
    private TextView fullScreenWeightValue;
    private Switch blurSwitch;
    private Switch fadeSwitch;
    private Switch advancedSwitch;
    private Switch karaokeMimicSwitch;
    private Switch localWordSwitch;
    private Switch lyricsTranslationSwitch;
    private RadioGroup alignmentGroup;
    private RadioGroup wordAnimationGroup;
    private RadioGroup blurModeGroup;
    private RadioGroup rowTextGroup;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lyrics_settings);

        sizeSeek = (SeekBar) findViewById(R.id.seek_lyrics_size);
        sizeValue = (TextView) findViewById(R.id.tv_lyrics_size_value);
        preview = (TextView) findViewById(R.id.tv_lyrics_preview);
        delaySeek = (SeekBar) findViewById(R.id.seek_lyrics_delay);
        delayValue = (TextView) findViewById(R.id.tv_lyrics_delay_value);
        fullScreenSizeSeek = (SeekBar) findViewById(R.id.seek_lyrics_fullscreen_size);
        fullScreenSizeValue = (TextView) findViewById(R.id.tv_lyrics_fullscreen_size_value);
        blurStrengthSeek = (SeekBar) findViewById(R.id.seek_lyrics_blur_strength);
        blurStrengthValue = (TextView) findViewById(R.id.tv_lyrics_blur_strength_value);
        weightSeek = (SeekBar) findViewById(R.id.seek_lyrics_weight);
        weightValue = (TextView) findViewById(R.id.tv_lyrics_weight_value);
        fullScreenWeightSeek = (SeekBar) findViewById(R.id.seek_lyrics_fullscreen_weight);
        fullScreenWeightValue = (TextView) findViewById(R.id.tv_lyrics_fullscreen_weight_value);
        blurSwitch = (Switch) findViewById(R.id.switch_lyrics_blur);
        fadeSwitch = (Switch) findViewById(R.id.switch_lyrics_fade);
        advancedSwitch = (Switch) findViewById(R.id.switch_lyrics_advanced);
        karaokeMimicSwitch = (Switch) findViewById(R.id.switch_lyrics_karaoke_mimic);
        localWordSwitch = (Switch) findViewById(R.id.switch_lyrics_local_word);
        lyricsTranslationSwitch = (Switch) findViewById(R.id.switch_lyrics_translation);
        alignmentGroup = (RadioGroup) findViewById(R.id.group_lyrics_alignment);
        wordAnimationGroup = (RadioGroup) findViewById(R.id.group_lyrics_word_animation);
        blurModeGroup = (RadioGroup) findViewById(R.id.group_lyrics_blur_mode);
        rowTextGroup = (RadioGroup) findViewById(R.id.group_lyrics_row_text);

        // 功能 1：歌词文字大小（SeekBar 的刻度 = sp - 最小值）
        sizeSeek.setMax(PlayerPreferences.LYRICS_TEXT_SIZE_MAX_SP
                - PlayerPreferences.LYRICS_TEXT_SIZE_MIN_SP);
        sizeSeek.setProgress(PlayerPreferences.getLyricsTextSizeSp(this)
                - PlayerPreferences.LYRICS_TEXT_SIZE_MIN_SP);
        sizeSeek.setOnSeekBarChangeListener(new SizeSeekListener());
        updateSizeValue(sizeSeek.getProgress());

        // 模糊开关
        blurSwitch.setChecked(PlayerPreferences.isLyricsBlurEffectEnabled(this));
        fadeSwitch.setChecked(PlayerPreferences.isLyricsFadeEffectEnabled(this));
        advancedSwitch.setChecked(PlayerPreferences.isLyricsAdvancedEffectEnabled(this));
        karaokeMimicSwitch.setChecked(PlayerPreferences.isLyricsKaraokeMimic(this));
        localWordSwitch.setChecked(PlayerPreferences.isLocalWordLyricsEnabled(this));
        lyricsTranslationSwitch.setChecked(
                PlayerPreferences.isLyricsTranslationEnabled(this));

        // 全屏歌词字号百分比
        fullScreenSizeSeek.setMax(PlayerPreferences.LYRICS_FULLSCREEN_SCALE_MAX_PERCENT
                - PlayerPreferences.LYRICS_FULLSCREEN_SCALE_MIN_PERCENT);
        fullScreenSizeSeek.setProgress(PlayerPreferences.getLyricsFullScreenScalePercent(this)
                - PlayerPreferences.LYRICS_FULLSCREEN_SCALE_MIN_PERCENT);
        fullScreenSizeSeek.setOnSeekBarChangeListener(new FullScreenSizeSeekListener());
        updateFullScreenSizeValue(fullScreenSizeSeek.getProgress());

        // 边缘歌词模糊度
        blurStrengthSeek.setMax(100);
        blurStrengthSeek.setProgress(PlayerPreferences.getLyricsBlurStrength(this));
        blurStrengthSeek.setOnSeekBarChangeListener(new BlurStrengthSeekListener());
        updateBlurStrengthValue(blurStrengthSeek.getProgress());

        // 歌词文字粗细
        weightSeek.setMax(100);
        weightSeek.setProgress(PlayerPreferences.getLyricsTextWeight(this));
        weightSeek.setOnSeekBarChangeListener(new WeightSeekListener());
        updateWeightValue(weightSeek.getProgress());
        fullScreenWeightSeek.setMax(PlayerPreferences.LYRICS_FULLSCREEN_WEIGHT_MAX_PERCENT
                - PlayerPreferences.LYRICS_FULLSCREEN_WEIGHT_MIN_PERCENT);
        fullScreenWeightSeek.setProgress(PlayerPreferences.getLyricsFullScreenWeightPercent(this)
                - PlayerPreferences.LYRICS_FULLSCREEN_WEIGHT_MIN_PERCENT);
        fullScreenWeightSeek.setOnSeekBarChangeListener(new FullScreenWeightSeekListener());
        updateFullScreenWeightValue(fullScreenWeightSeek.getProgress());

        // 边缘模糊模式：低版本禁用系统模糊选项
        boolean systemBlurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        blurModeGroup.check(systemBlurSupported
                && PlayerPreferences.getLyricsBlurMode(this)
                        == PlayerPreferences.LYRICS_BLUR_MODE_SYSTEM
                ? R.id.radio_lyrics_blur_system : R.id.radio_lyrics_blur_default);
        if (!systemBlurSupported) {
            View systemBlur = findViewById(R.id.radio_lyrics_blur_system);
            systemBlur.setEnabled(false);
            systemBlur.setAlpha(0.5f);
        }

        // 歌词对齐
        alignmentGroup.check(PlayerPreferences.getLyricsAlignment(this)
                == PlayerPreferences.LYRICS_ALIGN_LEFT
                ? R.id.radio_lyrics_align_left : R.id.radio_lyrics_align_center);

        // 逐字歌词动画：光标扫过 / 仅颜色深浅
        wordAnimationGroup.check(PlayerPreferences.getLyricsWordAnimation(this)
                == PlayerPreferences.LYRICS_WORD_ANIMATION_COLOR
                ? R.id.radio_lyrics_word_color : R.id.radio_lyrics_word_cursor);

        // 功能 2：歌词延迟校准（SeekBar 的刻度 = 毫秒 → 档位）
        delaySeek.setMax(PlayerPreferences.lyricsDelaySteps() - 1);
        delaySeek.setProgress(PlayerPreferences.lyricsDelayProgress(
                PlayerPreferences.getLyricsDelayMs(this)));
        delaySeek.setOnSeekBarChangeListener(new DelaySeekListener());
        updateDelayValue(delaySeek.getProgress());

        // 功能 3：单行歌词显示原文还是译文
        rowTextGroup.check(PlayerPreferences.getSingleRowTextMode(this)
                == PlayerPreferences.LYRICS_ROW_TRANSLATION
                ? R.id.radio_lyrics_row_translation : R.id.radio_lyrics_row_original);

        findViewById(R.id.btn_lyrics_delay_reset).setOnClickListener(this);
        findViewById(R.id.btn_lyrics_cancel).setOnClickListener(this);
        findViewById(R.id.btn_lyrics_confirm).setOnClickListener(this);
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_lyrics_delay_reset) {
            delaySeek.setProgress(PlayerPreferences.lyricsDelayProgress(0));
        } else if (id == R.id.btn_lyrics_cancel) {
            setResult(RESULT_CANCELED);
            finish();
        } else if (id == R.id.btn_lyrics_confirm) {
            save();
        }
    }

    /** 拖动文字大小：实时更新右侧数值与示例文字（点「确定」后才写入设置）。 */
    private void updateSizeValue(int progress) {
        int sp = PlayerPreferences.LYRICS_TEXT_SIZE_MIN_SP + progress;
        sizeValue.setText(getString(R.string.lyrics_size_value, sp));
        preview.setTextSize(sp);
    }

    /** 拖动延迟：实时更新右侧文案（点「确定」后才写入设置）。 */
    private void updateDelayValue(int progress) {
        delayValue.setText(delayLabel(this, PlayerPreferences.lyricsDelayFromProgress(progress)));
    }

    private void updateFullScreenSizeValue(int progress) {
        int percent = PlayerPreferences.LYRICS_FULLSCREEN_SCALE_MIN_PERCENT + progress;
        fullScreenSizeValue.setText(getString(R.string.lyrics_fullscreen_size_value, percent));
    }

    private void updateBlurStrengthValue(int progress) {
        blurStrengthValue.setText(getString(R.string.lyrics_blur_strength_value, progress));
    }

    private void updateWeightValue(int progress) {
        weightValue.setText(getString(R.string.lyrics_weight_value, progress));
    }

    private void updateFullScreenWeightValue(int progress) {
        fullScreenWeightValue.setText(getString(R.string.lyrics_fullscreen_weight_value,
                PlayerPreferences.LYRICS_FULLSCREEN_WEIGHT_MIN_PERCENT + progress));
    }

    /** 延迟毫秒数 → 「歌词延后 0.5 秒 / 歌词提前 1.2 秒 / 无偏移」；设置主界面的摘要也用同一份文案。 */
    public static String delayLabel(Context context, int delayMs) {
        if (delayMs == 0) {
            return context.getString(R.string.settings_lyrics_delay_none);
        }
        String seconds = String.format(Locale.US, "%.1f", Math.abs(delayMs) / 1000f);
        return delayMs > 0
                ? context.getString(R.string.settings_lyrics_delay_late, seconds)
                : context.getString(R.string.settings_lyrics_delay_early, seconds);
    }

    private void save() {
        PlayerPreferences.setLyricsTextSizeSp(this,
                PlayerPreferences.LYRICS_TEXT_SIZE_MIN_SP + sizeSeek.getProgress());
        PlayerPreferences.setLyricsBlurEffectEnabled(this, blurSwitch.isChecked());
        PlayerPreferences.setLyricsFadeEffectEnabled(this, fadeSwitch.isChecked());
        PlayerPreferences.setLyricsAdvancedEffectEnabled(this, advancedSwitch.isChecked());
        PlayerPreferences.setLyricsKaraokeMimic(this, karaokeMimicSwitch.isChecked());
        PlayerPreferences.setLocalWordLyricsEnabled(this, localWordSwitch.isChecked());
        PlayerPreferences.setLyricsTranslationEnabled(this,
                lyricsTranslationSwitch.isChecked());
        PlayerPreferences.setLyricsFullScreenScalePercent(this,
                PlayerPreferences.LYRICS_FULLSCREEN_SCALE_MIN_PERCENT
                        + fullScreenSizeSeek.getProgress());
        PlayerPreferences.setLyricsBlurStrength(this, blurStrengthSeek.getProgress());
        PlayerPreferences.setLyricsTextWeight(this, weightSeek.getProgress());
        PlayerPreferences.setLyricsFullScreenWeightPercent(this,
                PlayerPreferences.LYRICS_FULLSCREEN_WEIGHT_MIN_PERCENT
                        + fullScreenWeightSeek.getProgress());
        PlayerPreferences.setLyricsBlurMode(this,
                blurModeGroup.getCheckedRadioButtonId() == R.id.radio_lyrics_blur_system
                        ? PlayerPreferences.LYRICS_BLUR_MODE_SYSTEM
                        : PlayerPreferences.LYRICS_BLUR_MODE_DEFAULT);
        PlayerPreferences.setLyricsAlignment(this,
                alignmentGroup.getCheckedRadioButtonId() == R.id.radio_lyrics_align_left
                        ? PlayerPreferences.LYRICS_ALIGN_LEFT
                        : PlayerPreferences.LYRICS_ALIGN_CENTER);
        PlayerPreferences.setLyricsWordAnimation(this,
                wordAnimationGroup.getCheckedRadioButtonId() == R.id.radio_lyrics_word_color
                        ? PlayerPreferences.LYRICS_WORD_ANIMATION_COLOR
                        : PlayerPreferences.LYRICS_WORD_ANIMATION_CURSOR);
        PlayerPreferences.setLyricsDelayMs(this,
                PlayerPreferences.lyricsDelayFromProgress(delaySeek.getProgress()));
        PlayerPreferences.setSingleRowTextMode(this,
                rowTextGroup.getCheckedRadioButtonId() == R.id.radio_lyrics_row_translation
                        ? PlayerPreferences.LYRICS_ROW_TRANSLATION
                        : PlayerPreferences.LYRICS_ROW_ORIGINAL);
        setResult(RESULT_OK);
        finish();
    }

    private final class SizeSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateSizeValue(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    private final class DelaySeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateDelayValue(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    private final class FullScreenSizeSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateFullScreenSizeValue(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    private final class BlurStrengthSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateBlurStrengthValue(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    private final class WeightSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateWeightValue(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    private final class FullScreenWeightSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateFullScreenWeightValue(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
