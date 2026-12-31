package com.vinnineo.ijoydash;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** v45_36: тонкий трамплин на вкладку ТЕЛЕФОН (один UI, без дубля).
 *  DIAL/CALL-интенты (tel:) и кнопка ТЕЛЕФОН в настройках открывают MainActivity
 *  на вкладке ТЕЛЕФОН; внешний запрос только заполняет номер. */
public class PhoneActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        openDialPad(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openDialPad(intent);
    }

    private void openDialPad(Intent src) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        i.putExtra("show_tab", 2);   // TAB_PHONE
        if (src != null && src.getData() != null && "tel".equals(src.getData().getScheme())) {
            i.putExtra("phone_number", src.getData().getSchemeSpecificPart());
        }
        startActivity(i);
        finish();
    }
}
