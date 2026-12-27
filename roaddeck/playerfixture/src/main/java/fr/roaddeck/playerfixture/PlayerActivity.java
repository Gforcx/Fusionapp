package fr.roaddeck.playerfixture;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Independent resizable window for the Android 10 device tests. No playback on open. */
public final class PlayerActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(34,24,34,24);
        root.setBackgroundColor(Color.rgb(17,21,39));
        root.setFocusableInTouchMode(true);
        TextView title=new TextView(this);
        title.setText("Lecteur de test");
        title.setTextSize(25);
        title.setTextColor(Color.WHITE);
        root.addView(title);
        EditText search=new EditText(this);
        search.setId(R.id.search);
        search.setHint("Rechercher un morceau");
        search.setSingleLine(true);
        root.addView(search,new LinearLayout.LayoutParams(-1,-2));
        setContentView(root);
        root.requestFocus();
    }
    @Override public void onBackPressed(){finish();}
}
