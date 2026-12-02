package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 音源管理：添加多个音源、调整顺序、清除用户音源，并可进入音质检测。
 */
public class LxSourceSettingsActivity extends ThemedActivity implements View.OnClickListener {

    private static final int REQUEST_PICK_SOURCE = 42;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<LxSource.Source> sources = new ArrayList<LxSource.Source>();
    private ListView listView;
    private SourceAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lx_source_settings);
        listView = (ListView) findViewById(R.id.lx_sources_list);
        adapter = new SourceAdapter();
        listView.setAdapter(adapter);
        listView.setLongClickable(true);
        listView.setOnItemLongClickListener(new android.widget.AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(android.widget.AdapterView<?> parent, View view,
                    int position, long id) {
                showSourceDialog(position);
                return true;
            }
        });
        findViewById(R.id.btn_lx_source_add).setOnClickListener(this);
        findViewById(R.id.btn_lx_source_clear_all).setOnClickListener(this);
        findViewById(R.id.btn_lx_routing_settings).setOnClickListener(this);
        findViewById(R.id.btn_lx_sources_close).setOnClickListener(this);
        setupQualitySpinner();
        Switch wordLyrics = (Switch) findViewById(R.id.switch_online_word_lyrics);
        wordLyrics.setChecked(PlayerPreferences.isOnlineWordLyricsEnabled(this));
        wordLyrics.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                PlayerPreferences.setOnlineWordLyricsEnabled(
                        LxSourceSettingsActivity.this, isChecked);
            }
        });
        Switch segment = (Switch) findViewById(R.id.switch_segment_rendering);
        segment.setChecked(PlayerPreferences.isSegmentRenderingEnabled(this));
        segment.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                PlayerPreferences.setSegmentRenderingEnabled(
                        LxSourceSettingsActivity.this, isChecked);
            }
        });
        setupMultiSourceSettings();
        refresh();
    }

    private void setupMultiSourceSettings() {
        final Switch multi = (Switch) findViewById(R.id.switch_multi_source);
        final Spinner count = (Spinner) findViewById(R.id.lx_multi_source_count_spinner);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item,
                new String[]{"2", "3", "4"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        count.setAdapter(adapter);
        int saved = PlayerPreferences.getMultiSourceResolveCount(this);
        count.setSelection(Math.max(0, Math.min(2, saved - 2)));
        multi.setChecked(PlayerPreferences.isMultiSourceResolveEnabled(this));
        count.setEnabled(multi.isChecked());
        multi.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                PlayerPreferences.setMultiSourceResolveEnabled(
                        LxSourceSettingsActivity.this, isChecked);
                count.setEnabled(isChecked);
            }
        });
        count.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                PlayerPreferences.setMultiSourceResolveCount(
                        LxSourceSettingsActivity.this, position + 2);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void setupQualitySpinner() {
        Spinner spinner = (Spinner) findViewById(R.id.lx_source_quality_spinner);
        ArrayAdapter<CharSequence> qualities = ArrayAdapter.createFromResource(this,
                R.array.lx_qualities, android.R.layout.simple_spinner_item);
        qualities.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(qualities);
        String quality = PlayerPreferences.getLxQuality(this);
        String[] codes = {"128k", "320k", "flac", "flac24bit", "master"};
        int selected = 1;
        for (int i = 0; i < codes.length; i++) {
            if (codes[i].equals(quality)) {
                selected = i;
                break;
            }
        }
        spinner.setSelection(selected);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String[] values = {"128k", "320k", "flac", "flac24bit", "master"};
                if (position >= 0 && position < values.length) {
                    PlayerPreferences.setLxQuality(LxSourceSettingsActivity.this,
                            values[position]);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_lx_source_add) {
            pickSource();
        } else if (id == R.id.btn_lx_source_clear_all) {
            confirmClear();
        } else if (id == R.id.btn_lx_routing_settings) {
            startActivity(new Intent(this, LxRoutingActivity.class));
        } else if (id == R.id.btn_lx_sources_close) {
            finish();
        }
    }

    private void refresh() {
        sources.clear();
        sources.addAll(LxSource.list(this));
        adapter.notifyDataSetChanged();
    }

    private void pickSource() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_PICK_SOURCE);
        } catch (Exception e) {
            Toast.makeText(this, R.string.lx_source_no_picker, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_SOURCE || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        Toast.makeText(this, R.string.lx_source_importing, Toast.LENGTH_SHORT).show();
        new Thread(new ImportTask(uri)).start();
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_sources_clear)
                .setMessage(R.string.lx_sources_clear_confirm)
                .setNegativeButton(R.string.lx_sources_close_dialog, null)
                .setPositiveButton(R.string.lx_sources_clear, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        LxSource.clear(LxSourceSettingsActivity.this);
                        refresh();
                        Toast.makeText(LxSourceSettingsActivity.this,
                                R.string.lx_sources_clear_done, Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void showSourceDialog(final int position) {
        if (position < 0 || position >= sources.size()) {
            return;
        }
        final LxSource.Source source = sources.get(position);
        String toggle = getString(source.enabled
                ? R.string.lx_sources_disable : R.string.lx_sources_enable);
        final String[] actions = source.builtIn
                ? new String[]{getString(R.string.lx_sources_detect),
                        getString(R.string.lx_sources_detect_update), toggle}
                : new String[]{getString(R.string.lx_sources_detect),
                        getString(R.string.lx_sources_detect_update), toggle,
                        getString(R.string.lx_sources_delete)};
        new AlertDialog.Builder(this)
                .setTitle(source.name)
                .setItems(actions, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            openDetection(position, false);
                        } else if (which == 1) {
                            openDetection(position, true);
                        } else if (which == 2) {
                            LxSource.setEnabled(LxSourceSettingsActivity.this,
                                    position, !source.enabled);
                            refresh();
                        } else if (which == 3 && !source.builtIn) {
                            confirmDeleteSource(position, source.name);
                        }
                    }
                })
                .show();
    }

    private void openDetection(int position, boolean updateMode) {
        Intent intent = new Intent(this, LxSourceDetectActivity.class);
        intent.putExtra(LxSourceDetectActivity.EXTRA_INDEX, position);
        intent.putExtra(LxSourceDetectActivity.EXTRA_UPDATE, updateMode);
        startActivity(intent);
    }

    private void confirmDeleteSource(final int position, String name) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_sources_delete)
                .setMessage(getString(R.string.lx_sources_delete_confirm, name))
                .setNegativeButton(R.string.lx_sources_close_dialog, null)
                .setPositiveButton(R.string.lx_sources_delete,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                if (LxSource.remove(LxSourceSettingsActivity.this, position)) {
                                    refresh();
                                    Toast.makeText(LxSourceSettingsActivity.this,
                                            R.string.lx_sources_deleted,
                                            Toast.LENGTH_SHORT).show();
                                }
                            }
                        })
                .show();
    }

    private void move(int from, int to) {
        if (!LxSource.move(this, from, to)) {
            Toast.makeText(this, R.string.lx_sources_move_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        refresh();
    }

    private final class ImportTask implements Runnable {
        private final Uri uri;

        ImportTask(Uri uri) {
            this.uri = uri;
        }

        @Override
        public void run() {
            final String error = LxSource.importFrom(LxSourceSettingsActivity.this, uri);
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (error != null) {
                        Toast.makeText(LxSourceSettingsActivity.this,
                                getString(R.string.lx_sources_import_failed, error),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    refresh();
                    Toast.makeText(LxSourceSettingsActivity.this,
                            R.string.lx_sources_imported, Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    private final class SourceAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return sources.size();
        }

        @Override
        public Object getItem(int position) {
            return sources.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(final int position, View convertView, ViewGroup parent) {
            LinearLayout row = new LinearLayout(LxSourceSettingsActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(10), dp(8), dp(10));
            row.setBackgroundResource(PlayerPreferences.getDesignStyle(LxSourceSettingsActivity.this)
                    == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS
                    ? R.drawable.bg_glass_card : R.drawable.bg_md3_card);
            row.setLongClickable(true);
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showSourceDialog(position);
                    return true;
                }
            });
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // 单击不再打开菜单，保留上行/下行排序按钮的操作。
                }
            });

            LinearLayout texts = new LinearLayout(LxSourceSettingsActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textParams =
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(texts, textParams);

            LxSource.Source source = sources.get(position);
            TextView name = new TextView(LxSourceSettingsActivity.this);
            name.setText(source.name);
            name.setTextColor(getColor(R.color.md3_text_primary));
            name.setTextSize(15f);
            name.setAlpha(source.enabled ? 1f : 0.55f);
            name.setTypeface(name.getTypeface(), android.graphics.Typeface.BOLD);
            name.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showSourceDialog(position);
                    return true;
                }
            });
            texts.addView(name);

            TextView detail = new TextView(LxSourceSettingsActivity.this);
            detail.setText(getString(R.string.lx_sources_order, position + 1)
                    + " · " + formatSize(source.size(LxSourceSettingsActivity.this))
                    + (source.builtIn ? " · " + getString(R.string.lx_sources_builtin) : "")
                    + (source.enabled ? "" : " · " + getString(R.string.lx_sources_disabled)));
            detail.setTextColor(getColor(R.color.md3_text_secondary));
            detail.setTextSize(12f);
            detail.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showSourceDialog(position);
                    return true;
                }
            });
            texts.addView(detail);

            ImageButton up = arrowButton(R.drawable.ic_arrow_up);
            up.setEnabled(position > 0);
            up.setContentDescription(getString(R.string.lx_routing_move_up));
            up.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    move(position, position - 1);
                }
            });
            row.addView(up, new LinearLayout.LayoutParams(dp(42), dp(38)));

            ImageButton down = arrowButton(R.drawable.ic_arrow_down);
            down.setEnabled(position < sources.size() - 1);
            down.setContentDescription(getString(R.string.lx_routing_move_down));
            down.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    move(position, position + 1);
                }
            });
            row.addView(down, new LinearLayout.LayoutParams(dp(42), dp(38)));
            return row;
        }

        private ImageButton arrowButton(int drawable) {
            ImageButton button = new ImageButton(LxSourceSettingsActivity.this);
            button.setImageResource(drawable);
            button.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
            button.setPadding(dp(8), dp(7), dp(8), dp(7));
            button.setColorFilter(getColor(R.color.md3_text_primary));
            button.setBackgroundResource(PlayerPreferences.getDesignStyle(LxSourceSettingsActivity.this)
                    == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS
                    ? R.drawable.bg_glass_card : R.drawable.bg_md3_card);
            return button;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(java.util.Locale.US, "%.1f KB", bytes / 1024f);
        }
        return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024f * 1024f));
    }
}
