package com.kailor.rokidgemini.glasses;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

/**
 * Lightweight raw-Parcel Binder client to Rokid's MasterAssistService.
 * Used to cleanly dismiss the stock Rokid AI overlay/scene when ACTION_AI_START
 * triggers Gemini Live so the stock assistant does not compete for the microphone.
 */
public final class AssistDismissBridge {
    private static final String TAG = "AssistDismissBridge";
    private static final String ASSIST_PKG = "com.rokid.os.sprite.assistserver";
    private static final String ASSIST_SVC = "com.rokid.os.sprite.assist.MasterAssistService";
    private static final String DESCRIPTOR = "com.rokid.os.sprite.assist.server.IAssistServer";
    private static final int TX_CONTROL_MSG_JSON = 3;

    private final Context context;
    private volatile IBinder binder;
    private volatile boolean bound;

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            binder = service;
            Log.i(TAG, "Bound to Rokid MasterAssistService");
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            binder = null;
            bound = false;
            Log.w(TAG, "Disconnected from Rokid MasterAssistService");
        }
    };

    public AssistDismissBridge(Context context) {
        this.context = context.getApplicationContext();
    }

    public void bind() {
        if (bound) return;
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(ASSIST_PKG, ASSIST_SVC));
            bound = context.bindService(intent, conn, Context.BIND_AUTO_CREATE);
            Log.i(TAG, "bindService MasterAssistService -> " + bound);
        } catch (Throwable t) {
            Log.w(TAG, "Could not bind MasterAssistService: " + t.getMessage());
        }
    }

    public void unbind() {
        if (!bound) return;
        try {
            context.unbindService(conn);
        } catch (Throwable ignored) {
        }
        bound = false;
        binder = null;
    }

    public boolean sendControlJson(String json) {
        IBinder b = binder;
        if (b == null || !b.isBinderAlive()) {
            return false;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(context.getPackageName());
            data.writeString(json);
            boolean ok = b.transact(TX_CONTROL_MSG_JSON, data, reply, 0);
            reply.readException();
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "controlMsgJson failed for " + json + ": " + t.getMessage());
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * Asks Rokid's assistserver to exit any active stock AI / launcher scene
     * so Gemini Live can hold exclusive mic & foreground HUD focus.
     */
    public void dismissStockAi() {
        sendControlJson("{\"type\":\"cmd_scene_stop_by_launcher\",\"data\":{}}");
        sendControlJson("{\"type\":\"cmd_system_quit_app\",\"data\":{}}");
    }
}
