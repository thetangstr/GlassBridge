package com.kailor.rokidgemini.phone;

import android.app.PendingIntent;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Opens the setup/control screen; the glasses temple gesture starts a session. */
public final class GeminiBridgeTileService extends TileService {
    @Override public void onStartListening() { super.onStartListening(); updateTile(); }
    @Override public void onClick() {
        super.onClick();
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("from_user_tap", true);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pending = PendingIntent.getActivity(this, 11, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pending);
        } else {
            openLegacyTile(open);
        }
        updateTile();
    }
    // Only invoked on API 31-33; the PendingIntent overload was added in API 34.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private void openLegacyTile(Intent open) { startActivityAndCollapse(open); }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel("GlassBridge");
        tile.setSubtitle(GeminiBridgeService.isServiceRunning
                ? (GeminiBridgeService.isGlassesSessionActive ? "Glasses connected" : "Standby") : "Off");
        tile.setState(GeminiBridgeService.isServiceRunning ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
