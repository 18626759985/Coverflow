package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 在线歌单歌曲取源规则：按歌手或按平台指定音源。
 */
public class LxRoutingActivity extends ThemedActivity implements View.OnClickListener {

    private static final String[] PLATFORMS = {
            LxOnlineSearch.PLATFORM_WY,
            LxOnlineSearch.PLATFORM_KW,
            LxOnlineSearch.PLATFORM_KG,
            LxOnlineSearch.PLATFORM_TX,
            LxOnlineSearch.PLATFORM_MG
    };

    private final List<LxRouting.Rule> rules = new ArrayList<LxRouting.Rule>();
    private final List<LxSource.Source> sources = new ArrayList<LxSource.Source>();
    private ListView listView;
    private RuleAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lx_routing);
        listView = (ListView) findViewById(R.id.lx_routing_list);
        adapter = new RuleAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view,
                    final int position, long id) {
                new AlertDialog.Builder(LxRoutingActivity.this)
                        .setTitle(R.string.lx_routing_delete_title)
                        .setMessage(LxRouting.describe(LxRoutingActivity.this,
                                rules.get(position)))
                        .setNegativeButton(R.string.lx_sources_close_dialog, null)
                        .setPositiveButton(R.string.lx_sources_delete,
                                new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        LxRouting.remove(LxRoutingActivity.this, position);
                                        refresh();
                                    }
                                })
                        .show();
                return true;
            }
        });
        findViewById(R.id.btn_lx_routing_add).setOnClickListener(this);
        findViewById(R.id.btn_lx_routing_close).setOnClickListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        sources.clear();
        sources.addAll(LxSource.list(this));
        rules.clear();
        rules.addAll(LxRouting.list(this));
        adapter.notifyDataSetChanged();
    }

    private void moveRule(int from, int to) {
        if (!LxRouting.move(this, from, to)) {
            Toast.makeText(this, R.string.lx_routing_move_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        refresh();
    }

    private void confirmDelete(final int position) {
        if (position < 0 || position >= rules.size()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_routing_delete_title)
                .setMessage(LxRouting.describe(this, rules.get(position)))
                .setNegativeButton(R.string.lx_sources_close_dialog, null)
                .setPositiveButton(R.string.lx_sources_delete,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                LxRouting.remove(LxRoutingActivity.this, position);
                                refresh();
                            }
                        })
                .show();
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_lx_routing_add) {
            chooseType();
        } else if (id == R.id.btn_lx_routing_close) {
            finish();
        }
    }

    private void chooseType() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_routing_type)
                .setItems(new String[]{getString(R.string.lx_routing_artist),
                        getString(R.string.lx_routing_song),
                        getString(R.string.lx_routing_platform)}, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            showArtistDialog();
                        } else if (which == 1) {
                            showSongDialog();
                        } else {
                            showPlatformDialog();
                        }
                    }
                })
                .show();
    }

    private void showArtistDialog() {
        if (sources.isEmpty()) {
            Toast.makeText(this, R.string.lx_routing_source_required, Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout form = formContainer();
        EditText artist = new EditText(this);
        artist.setHint(R.string.lx_routing_artist_hint);
        artist.setInputType(InputType.TYPE_CLASS_TEXT);
        form.addView(artist, matchWrap());

        form.addView(label(R.string.lx_routing_source_label));
        final Spinner sourceSpinner = sourceSpinner();
        form.addView(sourceSpinner, matchWrap());

        form.addView(label(R.string.lx_routing_platform_label));
        final Spinner platformSpinner = new Spinner(this);
        List<String> platforms = new ArrayList<String>();
        platforms.add(getString(R.string.lx_routing_any_platform));
        for (String code : PLATFORMS) {
            platforms.add(LxOnlineSearch.label(this, code));
        }
        platformSpinner.setAdapter(new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, platforms));
        form.addView(platformSpinner, matchWrap());

        form.addView(label(R.string.lx_routing_mode_label));
        final Spinner modeSpinner = modeSpinner();
        form.addView(modeSpinner, matchWrap());

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.lx_routing_artist)
                .setView(form)
                .setNegativeButton(R.string.lx_sources_close_dialog, null)
                .setPositiveButton(R.string.lx_routing_add, null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                String name = artist.getText().toString().trim();
                                if (name.length() == 0) {
                                    Toast.makeText(LxRoutingActivity.this,
                                            R.string.lx_routing_artist_required,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                LxRouting.Rule rule = new LxRouting.Rule();
                                rule.type = LxRouting.TYPE_ARTIST;
                                rule.artist = name;
                                int platformIndex = platformSpinner.getSelectedItemPosition();
                                rule.platform = platformIndex <= 0
                                        ? "" : PLATFORMS[platformIndex - 1];
                                rule.mode = selectedMode(modeSpinner);
                                fillSource(rule, sources.get(sourceSpinner.getSelectedItemPosition()));
                                LxRouting.add(LxRoutingActivity.this, rule);
                                refresh();
                                dialog.dismiss();
                            }
                        });
            }
        });
        dialog.show();
    }

    private void showSongDialog() {
        if (sources.isEmpty()) {
            Toast.makeText(this, R.string.lx_routing_source_required, Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout form = formContainer();
        EditText song = new EditText(this);
        song.setHint(R.string.lx_routing_song_hint);
        song.setInputType(InputType.TYPE_CLASS_TEXT);
        form.addView(song, matchWrap());

        form.addView(label(R.string.lx_routing_source_label));
        final Spinner sourceSpinner = sourceSpinner();
        form.addView(sourceSpinner, matchWrap());

        form.addView(label(R.string.lx_routing_platform_label));
        final Spinner platformSpinner = new Spinner(this);
        List<String> platforms = new ArrayList<String>();
        platforms.add(getString(R.string.lx_routing_any_platform));
        for (String code : PLATFORMS) {
            platforms.add(LxOnlineSearch.label(this, code));
        }
        platformSpinner.setAdapter(new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, platforms));
        form.addView(platformSpinner, matchWrap());

        form.addView(label(R.string.lx_routing_mode_label));
        final Spinner modeSpinner = modeSpinner();
        form.addView(modeSpinner, matchWrap());

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.lx_routing_song)
                .setView(form)
                .setNegativeButton(R.string.lx_sources_close_dialog, null)
                .setPositiveButton(R.string.lx_routing_add, null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                String name = song.getText().toString().trim();
                                if (name.length() == 0) {
                                    Toast.makeText(LxRoutingActivity.this,
                                            R.string.lx_routing_song_required,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                LxRouting.Rule rule = new LxRouting.Rule();
                                rule.type = LxRouting.TYPE_SONG;
                                rule.song = name;
                                int platformIndex = platformSpinner.getSelectedItemPosition();
                                rule.platform = platformIndex <= 0
                                        ? "" : PLATFORMS[platformIndex - 1];
                                rule.mode = selectedMode(modeSpinner);
                                fillSource(rule, sources.get(sourceSpinner.getSelectedItemPosition()));
                                LxRouting.add(LxRoutingActivity.this, rule);
                                refresh();
                                dialog.dismiss();
                            }
                        });
            }
        });
        dialog.show();
    }

    private Spinner modeSpinner() {
        Spinner spinner = new Spinner(this);
        List<String> modes = new ArrayList<String>();
        modes.add(getString(R.string.lx_routing_mode_default));
        modes.add(getString(R.string.lx_routing_mode_search));
        spinner.setAdapter(new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, modes));
        return spinner;
    }

    private int selectedMode(Spinner spinner) {
        return spinner.getSelectedItemPosition() == 1
                ? LxRouting.MODE_SEARCH_TITLE : LxRouting.MODE_DEFAULT;
    }

    private void showPlatformDialog() {
        if (sources.isEmpty()) {
            Toast.makeText(this, R.string.lx_routing_source_required, Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout form = formContainer();
        form.addView(label(R.string.lx_routing_platform_label));
        final Spinner platformSpinner = new Spinner(this);
        List<String> platforms = new ArrayList<String>();
        for (String code : PLATFORMS) {
            platforms.add(LxOnlineSearch.label(this, code));
        }
        platformSpinner.setAdapter(new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, platforms));
        form.addView(platformSpinner, matchWrap());

        form.addView(label(R.string.lx_routing_source_label));
        final Spinner sourceSpinner = sourceSpinner();
        form.addView(sourceSpinner, matchWrap());

        form.addView(label(R.string.lx_routing_mode_label));
        final Spinner modeSpinner = modeSpinner();
        form.addView(modeSpinner, matchWrap());

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.lx_routing_platform)
                .setView(form)
                .setNegativeButton(R.string.lx_sources_close_dialog, null)
                .setPositiveButton(R.string.lx_routing_add, null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                LxRouting.Rule rule = new LxRouting.Rule();
                                rule.type = LxRouting.TYPE_PLATFORM;
                                rule.platform = PLATFORMS[platformSpinner.getSelectedItemPosition()];
                                rule.mode = selectedMode(modeSpinner);
                                fillSource(rule, sources.get(sourceSpinner.getSelectedItemPosition()));
                                LxRouting.add(LxRoutingActivity.this, rule);
                                refresh();
                                dialog.dismiss();
                            }
                        });
            }
        });
        dialog.show();
    }

    private void fillSource(LxRouting.Rule rule, LxSource.Source source) {
        if (source == null) {
            return;
        }
        rule.sourceId = source.id;
        rule.sourceName = source.name;
    }

    private Spinner sourceSpinner() {
        Spinner spinner = new Spinner(this);
        List<String> names = new ArrayList<String>();
        for (LxSource.Source source : sources) {
            names.add(source.name + (source.enabled ? "" : "（已禁用）"));
        }
        spinner.setAdapter(new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, names));
        return spinner;
    }

    private LinearLayout formContainer() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(4));
        return form;
    }

    private TextView label(int text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(getColor(R.color.md3_text_primary));
        label.setTextSize(13f);
        label.setPadding(0, dp(12), 0, dp(4));
        return label;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private final class RuleAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rules.size();
        }

        @Override
        public Object getItem(int position) {
            return rules.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row = new LinearLayout(LxRoutingActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(13), dp(8), dp(13));
            row.setLongClickable(true);
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    confirmDelete(position);
                    return true;
                }
            });
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                }
            });
            row.setBackgroundResource(PlayerPreferences.getDesignStyle(LxRoutingActivity.this)
                    == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS
                    ? R.drawable.bg_glass_card : R.drawable.bg_md3_card);

            LinearLayout texts = new LinearLayout(LxRoutingActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView title = new TextView(LxRoutingActivity.this);
            title.setText(rules.get(position).isArtist()
                    ? R.string.lx_routing_artist
                    : rules.get(position).isSong()
                            ? R.string.lx_routing_song : R.string.lx_routing_platform);
            title.setTextColor(getColor(R.color.md3_text_primary));
            title.setTextSize(15f);
            title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
            title.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    confirmDelete(position);
                    return true;
                }
            });
            texts.addView(title);

            TextView desc = new TextView(LxRoutingActivity.this);
            desc.setText(LxRouting.describe(LxRoutingActivity.this, rules.get(position)));
            desc.setTextColor(getColor(R.color.md3_text_secondary));
            desc.setTextSize(12f);
            desc.setPadding(0, dp(4), 0, 0);
            desc.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    confirmDelete(position);
                    return true;
                }
            });
            texts.addView(desc);

            ImageButton up = arrowButton(R.drawable.ic_arrow_up);
            up.setEnabled(position > 0);
            up.setContentDescription(getString(R.string.lx_routing_move_up));
            up.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    moveRule(position, position - 1);
                }
            });
            row.addView(up, new LinearLayout.LayoutParams(dp(40), dp(38)));

            ImageButton down = arrowButton(R.drawable.ic_arrow_down);
            down.setEnabled(position < rules.size() - 1);
            down.setContentDescription(getString(R.string.lx_routing_move_down));
            down.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    moveRule(position, position + 1);
                }
            });
            row.addView(down, new LinearLayout.LayoutParams(dp(40), dp(38)));
            return row;
        }

        private ImageButton arrowButton(int drawable) {
            ImageButton button = new ImageButton(LxRoutingActivity.this);
            button.setImageResource(drawable);
            button.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
            button.setPadding(dp(8), dp(7), dp(8), dp(7));
            button.setColorFilter(getColor(R.color.md3_text_primary));
            button.setBackgroundResource(PlayerPreferences.getDesignStyle(LxRoutingActivity.this)
                    == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS
                    ? R.drawable.bg_glass_card : R.drawable.bg_md3_card);
            return button;
        }
    }
}
