package com.grapedjuice.ytmrs;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

public final class UpdateReceiver extends BroadcastReceiver {
    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirm);
                    return;
                } catch (Throwable e) {
                    android.util.Log.e("UpdateReceiver", "Failed to launch installer confirmation", e);
                }
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            return;
        }
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        android.util.Log.w("UpdateReceiver", "PackageInstaller status=" + status + " msg=" + msg);
        if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
            AndroidBridge.nativeOnUpdateInstallError(status, msg != null ? msg : "");
        }
    }
}
