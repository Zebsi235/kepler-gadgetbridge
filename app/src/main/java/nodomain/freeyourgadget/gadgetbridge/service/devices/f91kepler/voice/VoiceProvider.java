package nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.f91kepler.voice.VoicePolicy.*;

final class VoiceProvider {
    private static final ThreadPoolExecutor ipc = new ThreadPoolExecutor(0,1,5,TimeUnit.SECONDS,new SynchronousQueue<>());
    private static final String HELPER = "org.kepler.voicehelper";
    private static final Uri URI = Uri.parse("content://" + HELPER + ".plans");

    private static Bundle call(Context c, String method, Bundle data) {
        PackageManager pm = c.getPackageManager();
        var provider = pm.resolveContentProvider(URI.getAuthority(),0);
        if (provider == null || !HELPER.equals(provider.packageName)
                || pm.checkSignatures(c.getPackageName(),HELPER) != PackageManager.SIGNATURE_MATCH)
            throw new Blocked("Helper unavailable");
        try (var client = c.getContentResolver().acquireUnstableContentProviderClient(URI)) {
            if (client == null) throw new Blocked("Helper unavailable");
            Bundle result = client.call(method,null,data);
            if (result != null) return result;
        } catch (Exception ignored) { }
        throw new Blocked("Service unavailable");
    }

    static List<String> routes(Context c) {
        List<String> routes = new ArrayList<>();
        routes.add("Offline");
        try {
            List<String> offered = call(c,"routes",new Bundle()).getStringArrayList("routes");
            for (String name : List.of("Claude Code","Codex","Claude API","OpenAI API"))
                if (offered != null && offered.contains(name)) routes.add(name);
        } catch (Blocked ignored) { }
        return routes;
    }

    static List<Plan> plan(Context c, VoiceStore.State s, String words, long deadline, BooleanSupplier valid) {
        Bundle request = new Bundle();
        String id = UUID.randomUUID().toString();
        request.putString("id",id);
        request.putString("language",s.german ? "de" : "en");
        request.putString("route",s.route);
        request.putString("words",words);
        request.putLong("expires",System.currentTimeMillis() + deadline - SystemClock.elapsedRealtime());
        ArrayList<String> allowed = new ArrayList<>();
        for (Action a : s.allowed) if (a.fixed() || a == Action.ANSWER) allowed.add(a.name());
        request.putStringArrayList("allowed",allowed);
        if (!valid.getAsBoolean() || allowed.isEmpty()) throw new Blocked("Cancelled");
        FutureTask<Bundle> job = new FutureTask<>(() -> {
            if (!valid.getAsBoolean()) throw new Blocked("Cancelled");
            return call(c,"plan",request);
        });
        Bundle result;
        try {
            ipc.execute(job);
            result = job.get(Math.max(1,deadline-SystemClock.elapsedRealtime()-250),TimeUnit.MILLISECONDS);
        } catch (Exception failure) {
            job.cancel(true);
            throw new Blocked("Service unavailable");
        }
        if (!valid.getAsBoolean() || !id.equals(result.getString("id")) || result.size() != 3)
            throw new Blocked("Invalid response");
        String action = result.getString("action","");
        String answer = result.getString("answer","");
        if ("UNKNOWN".equals(action) && answer.isEmpty()) throw new Blocked("Not understood");
        if (!allowed.contains(action) || answer.length() > 240 || answer.matches("(?s).*\\p{Cntrl}.*")
                || ("ANSWER".equals(action) == answer.isBlank())) throw new Blocked("No safe match");
        return List.of(new Plan(Action.valueOf(action),answer,""));
    }
}
