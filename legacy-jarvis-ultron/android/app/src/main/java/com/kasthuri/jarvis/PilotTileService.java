package com.kasthuri.jarvis;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings shortcut into Ultron Pilot. Own code, Joyride inspired pattern. */
public class PilotTileService extends TileService {
    @Override public void onStartListening() { updateTile(); }
    @Override public void onTileAdded() { updateTile(); }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel("Jarvis Pilot");
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_pilot_tile));
        tile.setState(PilotSessionService.running ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(PilotSessionService.running ? "Session on" : "Open Ultron Pilot");
        }
        tile.updateTile();
    }

    @Override public void onClick() {
        Intent intent = new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_OPEN_PILOT, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pending = PendingIntent.getActivity(this, 21, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pending);
        } else {
            startActivityAndCollapse(intent);
        }
    }
}
