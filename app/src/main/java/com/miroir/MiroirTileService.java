package com.miroir;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import androidx.annotation.RequiresApi;

/** Quick Settings tile: stops a running stream, or opens the app to start one
 *  (the capture consent dialog needs an activity). */
@RequiresApi(api = Build.VERSION_CODES.N)
public class MiroirTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (MiroirService.isStreamActive()) {
            startService(new Intent(this, MiroirService.class).setAction(MiroirService.ACTION_STOP));
            return;
        }
        Intent start = new Intent(this, MainActivity.class)
            .setAction(MainActivity.ACTION_START_STREAM)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        // Unlock first so the consent dialog isn't hidden behind the keyguard
        unlockAndRun(() -> launch(start));
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @SuppressWarnings("deprecation")
    private void launch(Intent start) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, start,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        } else {
            startActivityAndCollapse(start);
        }
    }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean live = MiroirService.isStreamActive();
        tile.setState(live ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(getString(live ? R.string.tile_live : R.string.tile_off));
        }
        tile.updateTile();
    }

    /** Asks the system to call onStartListening again so the tile shows the new state. */
    static void requestUpdate(Context ctx) {
        try {
            TileService.requestListeningState(ctx, new ComponentName(ctx, MiroirTileService.class));
        } catch (RuntimeException ignored) {
            // Not added to Quick Settings, or the system refused: nothing to update
        }
    }
}
