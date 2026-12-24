package com.otbm.music;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * Widget de control de audio para la pantalla de inicio del Infinix Hot 20.
 */
public class MusicWidgetProvider extends AppWidgetProvider {

    public static void updateAll(Context context, String title, String subtitle, boolean isPlaying) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(context);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(context, MusicWidgetProvider.class));
        if (ids == null || ids.length == 0) return;
        for (int id : ids) {
            mgr.updateAppWidget(id, buildViews(context, title, subtitle, isPlaying));
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            mgr.updateAppWidget(id, buildViews(context, "Only The Best Music", "Toca para abrir tu música", false));
        }
    }

    private static RemoteViews buildViews(Context context, String title, String subtitle, boolean isPlaying) {
        RemoteViews rv = new RemoteViews(context.getPackageName(), R.layout.widget_music);
        rv.setTextViewText(R.id.widget_title, (title != null && !title.isEmpty()) ? title : "Only The Best Music");
        rv.setTextViewText(R.id.widget_sub, (subtitle != null && !subtitle.isEmpty()) ? subtitle : "Toca para abrir tu música");
        rv.setImageViewResource(R.id.widget_play,
                isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);

        Intent open = new Intent(context, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(context, 10, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_text_area, openPi);

        rv.setOnClickPendingIntent(R.id.widget_prev, serviceAction(context, MusicService.ACTION_PREV, 11));
        rv.setOnClickPendingIntent(R.id.widget_play, serviceAction(context, MusicService.ACTION_PLAY_PAUSE, 12));
        rv.setOnClickPendingIntent(R.id.widget_next, serviceAction(context, MusicService.ACTION_NEXT, 13));
        return rv;
    }

    private static PendingIntent serviceAction(Context context, String action, int reqCode) {
        Intent i = new Intent(context, MusicService.class);
        i.setAction(action);
        return PendingIntent.getService(context, reqCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
