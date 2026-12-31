package org.icvf.viewit;

import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Avisos de pedidos sin depender de la web.
 * Con la app en segundo plano Android congela la página, así que aquí, en Java,
 * se pregunta al servidor cada pocos segundos si hay un pedido y se muestra la notificación.
 */
@CapacitorPlugin(name = "ViewitPedidos")
public class PedidosPlugin extends Plugin {
    private static final int EVERY_SEC = 8;
    private static final String CHANNEL = "pedidos";

    private ScheduledExecutorService exec;
    private ScheduledFuture<?> task;
    private PowerManager.WakeLock wake;
    private volatile String baseUrl;
    private volatile String token;
    private volatile String lastNotified;
    private volatile boolean visible = true;
    private int fails = 0;

    @PluginMethod
    public void start(PluginCall call) {
        String url = call.getString("url");
        String tok = call.getString("token");
        if (url == null || tok == null) {
            call.reject("Faltan url o token");
            return;
        }
        baseUrl = url.replaceAll("/+$", "");
        token = tok;
        ensureChannel();
        if (task == null) {
            if (exec == null) exec = Executors.newSingleThreadScheduledExecutor();
            task = exec.scheduleWithFixedDelay(this::poll, 2, EVERY_SEC, TimeUnit.SECONDS);
        }
        holdWake(true);
        call.resolve();
    }

    @PluginMethod
    public void stop(PluginCall call) {
        stopPolling();
        call.resolve();
    }

    /** ¿Android deja a ViewIT funcionar sin restricciones de batería? */
    @PluginMethod
    public void batteryStatus(PluginCall call) {
        JSObject r = new JSObject();
        r.put("unrestricted", isIgnoringBattery());
        call.resolve(r);
    }

    /** Abre el diálogo del sistema para quitar a ViewIT el ahorro de batería. */
    @SuppressLint("BatteryLife")
    @PluginMethod
    public void askBatteryExemption(PluginCall call) {
        if (!isIgnoringBattery()) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getContext().getPackageName()));
                getActivity().startActivity(i);
            } catch (Exception e) {
                try {
                    getActivity().startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                } catch (Exception ignored) { }
            }
        }
        call.resolve();
    }

    @Override
    protected void handleOnPause() { visible = false; }

    @Override
    protected void handleOnResume() { visible = true; }

    @Override
    protected void handleOnDestroy() { stopPolling(); }

    private boolean isIgnoringBattery() {
        PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getContext().getPackageName());
    }

    private void stopPolling() {
        if (task != null) task.cancel(false);
        task = null;
        token = null;
        holdWake(false);
    }

    private void holdWake(boolean on) {
        try {
            if (on) {
                if (wake == null) {
                    PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
                    wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "viewit:pedidos");
                    wake.setReferenceCounted(false);
                }
                // Se renueva en cada consulta: si algo falla, se suelta solo
                wake.acquire(5 * 60 * 1000L);
            } else if (wake != null && wake.isHeld()) {
                wake.release();
            }
        } catch (Exception ignored) { }
    }

    private void poll() {
        String tok = token;
        if (tok == null) return;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(baseUrl + "/api/presence/pending").openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("Authorization", "Bearer " + tok);
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            if (code == 401) { stopPolling(); return; }
            if (code != 200) { fails++; return; }
            fails = 0;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject res = new JSONObject(sb.toString());
            if (!res.optBoolean("in_service", true)) { stopPolling(); return; }
            holdWake(true);
            JSONObject pr = res.optJSONObject("pending_request");
            if (pr == null) return;
            String id = pr.optString("id");
            if (id.isEmpty() || id.equals(lastNotified)) return;
            lastNotified = id;
            // Con la app abierta, el pedido ya aparece en pantalla
            if (!visible) notifyPedido(pr.optString("client_name", "Alguien"), pr.optString("description", ""));
        } catch (Exception e) {
            fails++;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getContext().getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Pedidos de video", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Avisa cuando alguien te pide transmitir");
        ch.enableVibration(true);
        ch.enableLights(true);
        nm.createNotificationChannel(ch);
    }

    @SuppressLint("MissingPermission")
    private void notifyPedido(String client, String description) {
        Context ctx = getContext();
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String body = (description.isEmpty() ? "" : description + ". ") + "Abre ViewIT para aceptar.";
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_viewit)
                .setColor(0xFFF4A300)
                .setContentTitle(client + " quiere ver tu zona")
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi);
        try {
            NotificationManagerCompat.from(ctx).notify(7000 + (Math.abs(lastNotified.hashCode()) % 1000), b.build());
        } catch (Exception ignored) { }
    }
}
