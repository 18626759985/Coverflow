package wza.Cover.flow;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 「扫描的文件夹」二级界面。
 *
 * <p>把文件夹选择从设置主界面里独立出来，列表拥有确定的高度（0dp + weight 1），
 * 因此它自己就能滚动，不会再出现「只能看到一行、其余条目既看不到也滑不动」的问题，
 * 也不再需要把长列表塞进设置界面的 ScrollView 里。
 *
 * <p>勾选结果在点「确定」时直接写入设置并立即生效；点「取消」不做任何改动。
 * 文件夹列表在后台线程读取（MediaStore 查询较慢），结果回主线程填充。
 */
public class FolderPickerActivity extends ThemedActivity implements View.OnClickListener {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<String> folderKeys = new ArrayList<String>();
    private final List<String> folderLabels = new ArrayList<String>();
    /** 打开界面时已保存的勾选；是否作为过滤条件由 folderFilterEnabled 决定。 */
    private final List<String> preselected = new ArrayList<String>();
    /** 当前勾选（是否扫描）的文件夹集合。 */
    private final Set<String> selectedFolders = new HashSet<String>();
    /** 打开界面时是否启用了文件夹过滤；未启用 = 扫描全部。 */
    private boolean folderFilterEnabled;

    private ListView folderList;
    private TextView folderStatus;
    private FolderAdapter folderAdapter;
    /** 在线歌单区：每份歌单一行复选框，未勾选的那份不显示在封面流。 */
    private LinearLayout playlistContainer;
    private TextView playlistEmpty;
    /** 当前列出的歌单复选框（{@code tag} 里存的是歌单 id）。 */
    private final List<CheckBox> playlistBoxes = new ArrayList<CheckBox>();
    /** 列表已填充完成前，不允许点「确定」保存，避免把空列表写进设置。 */
    private boolean loaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_folder_picker);

        folderList = (ListView) findViewById(R.id.folder_list);
        folderStatus = (TextView) findViewById(R.id.folder_status);
        playlistContainer = (LinearLayout) findViewById(R.id.playlist_container);
        playlistEmpty = (TextView) findViewById(R.id.playlist_empty);

        preselected.addAll(PlayerPreferences.getFolders(this));
        folderFilterEnabled = PlayerPreferences.isFolderFilterEnabled(this);

        // 在线歌单（LX 导入）：每份歌单一行复选框，勾选后才显示在封面流里
        rebuildPlaylistRows();
        folderAdapter = new FolderAdapter();
        folderList.setAdapter(folderAdapter);
        folderList.setChoiceMode(ListView.CHOICE_MODE_NONE);
        folderList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= folderKeys.size()) {
                    return;
                }
                Intent intent = new Intent(FolderPickerActivity.this, FolderSongsActivity.class);
                intent.putExtra(FolderSongsActivity.EXTRA_FOLDER, folderKeys.get(position));
                intent.putExtra(FolderSongsActivity.EXTRA_FOLDER_LABEL, folderLabels.get(position));
                startActivity(intent);
            }
        });

        findViewById(R.id.btn_select_all).setOnClickListener(this);
        findViewById(R.id.btn_select_none).setOnClickListener(this);
        findViewById(R.id.btn_folders_cancel).setOnClickListener(this);
        findViewById(R.id.btn_folders_confirm).setOnClickListener(this);

        new Thread(new FolderScanTask()).start();
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_select_all) {
            setAllChecked(true);
        } else if (id == R.id.btn_select_none) {
            setAllChecked(false);
        } else if (id == R.id.btn_folders_cancel) {
            setResult(RESULT_CANCELED);
            finish();
        } else if (id == R.id.btn_folders_confirm) {
            save();
        }
    }

    /** 后台扫描完成后回主线程：填充列表并恢复上次的勾选状态。 */
    private void onFoldersLoaded(List<String> found) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        folderKeys.clear();
        folderLabels.clear();
        for (int i = 0; i < found.size(); i++) {
            String folder = found.get(i);
            folderKeys.add(folder);
            // 无法确定目录的曲目归入「其他」，避免出现空白行
            folderLabels.add(folder == null || folder.length() == 0
                    ? getString(R.string.folder_root) : folder);
        }
        folderAdapter.notifyDataSetChanged();
        loaded = true;

        selectedFolders.clear();
        for (int i = 0; i < folderKeys.size(); i++) {
            String key = folderKeys.get(i);
            if (!folderFilterEnabled || preselected.contains(key)) {
                selectedFolders.add(key);
            }
        }
        folderAdapter.notifyDataSetChanged();
        folderList.setVisibility(folderKeys.isEmpty() ? View.GONE : View.VISIBLE);
        folderStatus.setText(folderKeys.isEmpty()
                ? getString(R.string.settings_folders_empty)
                : getString(R.string.settings_folders_count, folderKeys.size())
                        + "\n" + getString(R.string.folder_manage_songs_hint));
    }

    /**
     * 重建「在线歌单」区：每一份已导入的歌单一行复选框，勾选状态来自设置。
     *
     * <p>没有导入过歌单时隐藏整个区域，只留下「尚未导入」的提示。</p>
     */
    private void rebuildPlaylistRows() {
        if (playlistContainer == null || playlistEmpty == null) {
            return;
        }
        playlistBoxes.clear();
        playlistContainer.removeAllViews();
        List<LxPlaylist.Playlist> lists = LxPlaylist.playlists(this);
        for (int i = 0; i < lists.size(); i++) {
            LxPlaylist.Playlist playlist = lists.get(i);
            CheckBox box = new CheckBox(this);
            box.setText(getString(R.string.folder_playlist_item,
                    playlist.name, playlist.songCount()));
            box.setTextColor(getColor(R.color.md3_text_primary));
            box.setTextSize(14f);
            box.setChecked(PlayerPreferences.isPlaylistEnabled(this, playlist.id));
            // tag 里记住歌单 id：保存时逐个回读勾选状态
            box.setTag(Long.valueOf(playlist.id));
            playlistContainer.addView(box);
            playlistBoxes.add(box);
        }
        playlistContainer.setVisibility(lists.isEmpty() ? View.GONE : View.VISIBLE);
        playlistEmpty.setVisibility(lists.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** 把每一份歌单的勾选写进设置；一份都没勾选时同时关掉总开关。 */
    private void savePlaylistSelection() {
        boolean anyChecked = false;
        for (int i = 0; i < playlistBoxes.size(); i++) {
            CheckBox box = playlistBoxes.get(i);
            Object tag = box.getTag();
            if (!(tag instanceof Long)) {
                continue;
            }
            boolean checked = box.isChecked();
            PlayerPreferences.setPlaylistEnabled(this, ((Long) tag).longValue(), checked);
            anyChecked = anyChecked || checked;
        }
        PlayerPreferences.setPlaylistIncluded(this, anyChecked);
    }

    private void setAllChecked(boolean checked) {
        selectedFolders.clear();
        if (checked) {
            selectedFolders.addAll(folderKeys);
        }
        folderAdapter.notifyDataSetChanged();
    }

    private void save() {
        // 在线歌单的勾选与文件夹列表无关：文件夹还没读完时也应当能保存它
        savePlaylistSelection();
        if (!loaded) {
            // 还在读取文件夹，此时保存会把「全部」误写成空集合
            setResult(RESULT_OK);
            finish();
            return;
        }
        List<String> picked = new ArrayList<String>();
        for (int i = 0; i < folderKeys.size(); i++) {
            if (selectedFolders.contains(folderKeys.get(i))) {
                picked.add(folderKeys.get(i));
            }
        }
        if (folderKeys.isEmpty()) {
            // 没有列出任何文件夹（未授权 / 扫描失败）：不改动原来的扫描范围
            setResult(RESULT_OK);
            finish();
            return;
        }
        if (picked.isEmpty()) {
            // 一项都不选：显式表示不扫描任何本地文件夹
            PlayerPreferences.setFolderSelection(this, picked, true);
        } else if (picked.size() == folderKeys.size()) {
            // 全选：等同于不限制，扫描全部文件夹（以后新加的文件夹也算）
            PlayerPreferences.setFolderSelection(this, new ArrayList<String>(), false);
        } else {
            PlayerPreferences.setFolderSelection(this, picked, true);
        }
        setResult(RESULT_OK);
        finish();
    }

    private final class FolderAdapter extends ArrayAdapter<String> {
        private final LayoutInflater inflater = LayoutInflater.from(FolderPickerActivity.this);

        FolderAdapter() {
            super(FolderPickerActivity.this, 0, folderLabels);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = inflater.inflate(R.layout.item_folder, parent, false);
            }
            CheckBox check = (CheckBox) view.findViewById(R.id.folder_check);
            TextView name = (TextView) view.findViewById(R.id.folder_name);
            final String folder = folderKeys.size() > position ? folderKeys.get(position) : "";
            name.setText(position < folderLabels.size() ? folderLabels.get(position) : "");
            check.setOnCheckedChangeListener(null);
            check.setChecked(selectedFolders.contains(folder));
            check.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    if (isChecked) {
                        selectedFolders.add(folder);
                    } else {
                        selectedFolders.remove(folder);
                    }
                }
            });
            return view;
        }
    }

    private final class FolderScanTask implements Runnable {
        @Override
        public void run() {
            final List<String> found = MusicLibrary.folders(FolderPickerActivity.this);
            mainHandler.post(new FolderResultTask(found));
        }
    }

    private final class FolderResultTask implements Runnable {
        private final List<String> result;

        FolderResultTask(List<String> result) {
            this.result = result;
        }

        @Override
        public void run() {
            onFoldersLoaded(result);
        }
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
