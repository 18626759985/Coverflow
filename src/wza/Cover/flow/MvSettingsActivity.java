package wza.Cover.flow;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.Toast;

import java.util.List;

/** MV 搜索设置：自动最佳匹配，并在应用内播放 B站 MV。 */
public class MvSettingsActivity extends ThemedActivity implements View.OnClickListener {

    private Switch autoBestSwitch;
    private EditText queryInput;
    private ProgressDialog progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mv_settings);
        autoBestSwitch = (Switch) findViewById(R.id.switch_mv_auto_best);
        queryInput = (EditText) findViewById(R.id.mv_query_input);
        autoBestSwitch.setChecked(PlayerPreferences.isMvAutoBest(this));
        autoBestSwitch.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(android.widget.CompoundButton buttonView,
                            boolean isChecked) {
                        PlayerPreferences.setMvAutoBest(MvSettingsActivity.this, isChecked);
                    }
                });
        findViewById(R.id.btn_mv_search_current).setOnClickListener(this);
        findViewById(R.id.btn_mv_search_query).setOnClickListener(this);
        findViewById(R.id.btn_mv_settings_close).setOnClickListener(this);
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_mv_search_current) {
            searchCurrent();
        } else if (id == R.id.btn_mv_search_query) {
            searchByName();
        } else if (id == R.id.btn_mv_settings_close) {
            finish();
        }
    }

    private void searchCurrent() {
        Track track = MainActivity.currentTrackSnapshot();
        if (track == null) {
            Toast.makeText(this, R.string.mv_no_track, Toast.LENGTH_SHORT).show();
            return;
        }
        showProgress(R.string.mv_searching);
        BiliApiHelper.search(this, track.title, track.artist,
                new BiliApiHelper.SearchCallback() {
                    @Override
                    public void onFinished(List<BiliApiHelper.MvItem> items, String error) {
                        hideProgress();
                        if (error != null && error.length() > 0) {
                            Toast.makeText(MvSettingsActivity.this,
                                    getString(R.string.mv_search_failed, error),
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (items == null || items.isEmpty()) {
                            Toast.makeText(MvSettingsActivity.this,
                                    getString(R.string.mv_search_failed, "没有结果"),
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (PlayerPreferences.isMvAutoBest(MvSettingsActivity.this)) {
                            resolveAndPlay(items.get(0));
                        } else {
                            choose(items);
                        }
                    }
                });
    }

    private void searchByName() {
        String query = queryInput.getText().toString().trim();
        if (query.length() == 0) {
            Toast.makeText(this, R.string.mv_search_name_required, Toast.LENGTH_SHORT).show();
            return;
        }
        showProgress(R.string.mv_searching);
        BiliApiHelper.searchByKeyword(this, query, new BiliApiHelper.SearchCallback() {
            @Override
            public void onFinished(List<BiliApiHelper.MvItem> items, String error) {
                hideProgress();
                if (error != null && error.length() > 0) {
                    Toast.makeText(MvSettingsActivity.this,
                            getString(R.string.mv_search_failed, error),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                if (items == null || items.isEmpty()) {
                    Toast.makeText(MvSettingsActivity.this,
                            getString(R.string.mv_search_failed, "没有结果"),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                choose(items);
            }
        });
    }

    private void choose(final List<BiliApiHelper.MvItem> items) {
        String[] labels = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            BiliApiHelper.MvItem item = items.get(i);
            labels[i] = item.title + " · " + item.author
                    + (item.duration.length() == 0 ? "" : "  " + item.duration);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.mv_choose_title)
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        resolveAndPlay(items.get(which));
                    }
                })
                .setNegativeButton(R.string.lx_download_cancel, null)
                .show();
    }

    private void resolveAndPlay(BiliApiHelper.MvItem item) {
        showProgress(R.string.mv_resolving);
        BiliApiHelper.resolvePlayUrl(this, item.bvid, new BiliApiHelper.PlayCallback() {
            @Override
            public void onFinished(String url, String error) {
                hideProgress();
                if (error != null && error.length() > 0 || url == null || url.length() == 0) {
                    Toast.makeText(MvSettingsActivity.this,
                            getString(R.string.mv_resolve_failed,
                                    error == null || error.length() == 0 ? "空地址" : error),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                MainActivity.pauseMusicForMv();
                Intent intent = new Intent(MvSettingsActivity.this, MvPlayerActivity.class);
                intent.putExtra(MvPlayerActivity.EXTRA_URL, url);
                startActivity(intent);
            }
        });
    }

    private void showProgress(int message) {
        hideProgress();
        progress = new ProgressDialog(this);
        progress.setMessage(getString(message));
        progress.setCancelable(false);
        progress.show();
    }

    private void hideProgress() {
        if (progress != null) {
            progress.dismiss();
            progress = null;
        }
    }

    @Override
    protected void onDestroy() {
        hideProgress();
        super.onDestroy();
    }
}
