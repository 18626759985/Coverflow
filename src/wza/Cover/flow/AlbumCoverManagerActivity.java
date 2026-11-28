package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 一级设置入口：上传专辑封面，并批量管理、删除已上传封面。
 */
public class AlbumCoverManagerActivity extends ThemedActivity implements View.OnClickListener {

    private static final int REQUEST_PICK_COVER = 71;

    private final List<AlbumCoverStore.Cover> covers = new ArrayList<AlbumCoverStore.Cover>();
    private final Set<String> selected = new HashSet<String>();
    private ListView listView;
    private CoverAdapter adapter;
    private Uri pendingUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_album_cover_manager);
        listView = (ListView) findViewById(R.id.album_cover_list);
        adapter = new CoverAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view,
                    int position, long id) {
                String key = covers.get(position).key();
                if (!selected.remove(key)) {
                    selected.add(key);
                }
                adapter.notifyDataSetChanged();
            }
        });
        findViewById(R.id.btn_album_cover_add).setOnClickListener(this);
        findViewById(R.id.btn_album_cover_select_all).setOnClickListener(this);
        findViewById(R.id.btn_album_cover_delete).setOnClickListener(this);
        findViewById(R.id.btn_album_cover_close).setOnClickListener(this);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        covers.clear();
        covers.addAll(AlbumCoverStore.list(this));
        selected.clear();
        adapter.notifyDataSetChanged();
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_album_cover_add) {
            pickCover();
        } else if (id == R.id.btn_album_cover_select_all) {
            if (selected.size() == covers.size()) {
                selected.clear();
            } else {
                selected.clear();
                for (AlbumCoverStore.Cover cover : covers) {
                    selected.add(cover.key());
                }
            }
            adapter.notifyDataSetChanged();
        } else if (id == R.id.btn_album_cover_delete) {
            confirmDelete();
        } else if (id == R.id.btn_album_cover_close) {
            finish();
        }
    }

    private void pickCover() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            startActivityForResult(intent, REQUEST_PICK_COVER);
        } catch (Exception e) {
            Toast.makeText(this, R.string.album_cover_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_COVER || resultCode != RESULT_OK || data == null) {
            return;
        }
        pendingUri = data.getData();
        showInfoDialog();
    }

    private void showInfoDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(4));
        final EditText album = new EditText(this);
        album.setHint(R.string.album_cover_album);
        form.addView(album, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final EditText artist = new EditText(this);
        artist.setHint(R.string.album_cover_artist);
        form.addView(artist, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.album_cover_dialog_title)
                .setView(form)
                .setNegativeButton(R.string.lx_sources_close_dialog, null)
                .setPositiveButton(R.string.album_cover_save, null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                String albumName = album.getText().toString().trim();
                                String artistName = artist.getText().toString().trim();
                                if (albumName.length() == 0) {
                                    Toast.makeText(AlbumCoverManagerActivity.this,
                                            R.string.album_cover_album_required,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                final Uri uri = pendingUri;
                                dialog.dismiss();
                                new Thread(new Runnable() {
                                    @Override
                                    public void run() {
                                        final String error = AlbumCoverStore.save(
                                                AlbumCoverManagerActivity.this,
                                                albumName, artistName, uri);
                                        runOnUiThread(new Runnable() {
                                            @Override
                                            public void run() {
                                                Toast.makeText(AlbumCoverManagerActivity.this,
                                                        error == null
                                                                ? R.string.album_cover_saved
                                                                : R.string.album_cover_failed,
                                                        Toast.LENGTH_SHORT).show();
                                                refresh();
                                            }
                                        });
                                    }
                                }).start();
                            }
                        });
            }
        });
        dialog.show();
    }

    private void confirmDelete() {
        if (selected.isEmpty()) {
            Toast.makeText(this, R.string.album_cover_none, Toast.LENGTH_SHORT).show();
            return;
        }
        final List<AlbumCoverStore.Cover> targets = new ArrayList<AlbumCoverStore.Cover>();
        for (AlbumCoverStore.Cover cover : covers) {
            if (selected.contains(cover.key())) {
                targets.add(cover);
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.album_cover_delete_selected)
                .setMessage(getString(R.string.album_cover_delete_confirm, targets.size()))
                .setNegativeButton(R.string.lx_sources_close_dialog, null)
                .setPositiveButton(R.string.lx_sources_delete,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                for (AlbumCoverStore.Cover cover : targets) {
                                    AlbumCoverStore.delete(AlbumCoverManagerActivity.this, cover);
                                }
                                refresh();
                            }
                        })
                .show();
    }

    private final class CoverAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return covers.size();
        }

        @Override
        public Object getItem(int position) {
            return covers.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row = new LinearLayout(AlbumCoverManagerActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(12), dp(14), dp(12));
            row.setBackgroundResource(PlayerPreferences.getDesignStyle(AlbumCoverManagerActivity.this)
                    == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS
                    ? R.drawable.bg_glass_card : R.drawable.bg_md3_card);
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String key = covers.get(position).key();
                    if (!selected.remove(key)) {
                        selected.add(key);
                    }
                    notifyDataSetChanged();
                }
            });

            final AlbumCoverStore.Cover cover = covers.get(position);
            CheckBox check = new CheckBox(AlbumCoverManagerActivity.this);
            check.setChecked(selected.contains(cover.key()));
            check.setClickable(false);
            check.setFocusable(false);
            row.addView(check, new LinearLayout.LayoutParams(dp(40), dp(44)));

            LinearLayout texts = new LinearLayout(AlbumCoverManagerActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView album = new TextView(AlbumCoverManagerActivity.this);
            album.setText(getString(R.string.album_cover_album_label, cover.album));
            album.setTextColor(getColor(R.color.md3_text_primary));
            album.setTextSize(15f);
            album.setTypeface(album.getTypeface(), android.graphics.Typeface.BOLD);
            texts.addView(album);

            TextView artist = new TextView(AlbumCoverManagerActivity.this);
            artist.setText(getString(R.string.album_cover_artist_label,
                    cover.artist.length() == 0
                            ? getString(R.string.lx_routing_any_platform) : cover.artist));
            artist.setTextColor(getColor(R.color.md3_text_secondary));
            artist.setTextSize(12f);
            texts.addView(artist);
            return row;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
