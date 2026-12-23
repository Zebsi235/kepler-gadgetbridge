package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.core.app.NotificationCompat;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

/** Non-exported. Carrier callbacks update only the original entry, even after a process restart. */
public final class VoiceReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        Uri data = intent.getData();
        if (data == null || data.getPathSegments().size() != 2) return;
        String id = data.getPathSegments().get(0);
        if ("timer".equals(data.getHost())) {
            GB.notify(id.hashCode(),new NotificationCompat.Builder(context,GB.NOTIFICATION_CHANNEL_HIGH_PRIORITY_ID)
                    .setSmallIcon(R.drawable.ic_notification).setContentTitle("Timer finished")
                    .setAutoCancel(true).build(),context);
            return;
        }
        VoiceStore.get(intent.getStringExtra("address")).carrier(id, "sent".equals(data.getHost()),
                Integer.parseInt(data.getLastPathSegment()), intent.getIntExtra("count",0),
                getResultCode() == Activity.RESULT_OK);
    }
}
