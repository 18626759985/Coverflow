package wza.Cover.flow;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;

/** 游戏列表：目前包含听歌猜曲。 */
public class GameActivity extends ThemedActivity implements View.OnClickListener {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_game);
        findViewById(R.id.btn_game_guess_simple).setOnClickListener(this);
        findViewById(R.id.btn_game_online_guess).setOnClickListener(this);
        findViewById(R.id.btn_game_guess_song).setOnClickListener(this);
        findViewById(R.id.btn_game_lyrics_chain).setOnClickListener(this);
        findViewById(R.id.btn_game_album_battle).setOnClickListener(this);
        findViewById(R.id.btn_game_close).setOnClickListener(this);
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_game_guess_song) {
            startActivity(new Intent(this, GuessSongActivity.class));
        } else if (id == R.id.btn_game_guess_simple) {
            Intent intent = new Intent(this, GuessSongActivity.class);
            intent.putExtra(GuessSongActivity.EXTRA_SIMPLE_MODE, true);
            startActivity(intent);
        } else if (id == R.id.btn_game_online_guess) {
            startActivity(new Intent(this, OnlineGuessActivity.class));
        } else if (id == R.id.btn_game_lyrics_chain) {
            startActivity(new Intent(this, LyricsChainActivity.class));
        } else if (id == R.id.btn_game_album_battle) {
            startActivity(new Intent(this, AlbumBattleActivity.class));
        } else if (id == R.id.btn_game_close) {
            finish();
        }
    }
}
