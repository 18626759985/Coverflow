package wza.Cover.flow;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

/** OpenAI 兼容 AI 接口配置。 */
public class AiSettingsActivity extends ThemedActivity implements View.OnClickListener {

    private EditText apiInput;
    private EditText keyInput;
    private EditText modelInput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_settings);
        apiInput = (EditText) findViewById(R.id.ai_api_input);
        keyInput = (EditText) findViewById(R.id.ai_key_input);
        modelInput = (EditText) findViewById(R.id.ai_model_input);
        apiInput.setText(PlayerPreferences.getAiApi(this));
        keyInput.setText(PlayerPreferences.getAiKey(this));
        modelInput.setText(PlayerPreferences.getAiModel(this));
        findViewById(R.id.btn_ai_save).setOnClickListener(this);
        findViewById(R.id.btn_ai_close).setOnClickListener(this);
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_ai_save) {
            String api = apiInput.getText().toString().trim();
            String key = keyInput.getText().toString().trim();
            String model = modelInput.getText().toString().trim();
            if (api.length() == 0 || key.length() == 0 || model.length() == 0) {
                Toast.makeText(this, R.string.ai_incomplete, Toast.LENGTH_SHORT).show();
                return;
            }
            PlayerPreferences.setAiApi(this, api);
            PlayerPreferences.setAiKey(this, key);
            PlayerPreferences.setAiModel(this, model);
            Toast.makeText(this, R.string.ai_saved, Toast.LENGTH_SHORT).show();
        } else if (id == R.id.btn_ai_close) {
            finish();
        }
    }
}
