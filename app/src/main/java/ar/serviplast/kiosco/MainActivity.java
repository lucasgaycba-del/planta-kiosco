package ar.serviplast.kiosco;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Kiosco de Planta: abre la dirección del sistema a pantalla completa y no deja salir.
 * Menú oculto: 5 toques seguidos en la esquina de arriba a la izquierda -> PIN.
 */
public class MainActivity extends Activity {

    private static final String PIN_INICIAL = "1234";
    private static boolean desbloqueado = false;      // modo mantenimiento (hasta "Volver a bloquear" o reiniciar la app)

    private WebView web;
    private SharedPreferences prefs;
    private DevicePolicyManager dpm;
    private ComponentName admin;
    private final Handler h = new Handler(Looper.getMainLooper());
    private int toques = 0;
    private long primerToque = 0;

    private final Runnable reintento = () -> {
        String u = url();
        if (!u.isEmpty()) web.loadUrl(u);
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("kiosco", MODE_PRIVATE);
        dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        admin = new ComponentName(this, Admin.class);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Color.WHITE);
        web = new WebView(this);
        raiz.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (Build.VERSION.SDK_INT >= 30) {
            // pantalla completa: el teclado no tapa el campo donde se escribe
            raiz.setOnApplyWindowInsetsListener((v, ins) -> {
                Insets ime = ins.getInsets(WindowInsets.Type.ime());
                v.setPadding(0, 0, 0, ime.bottom);
                return ins;
            });
        }
        setContentView(raiz);

        configurarWeb();
        prepararDuenio();
        pantallaCompleta();

        if (url().isEmpty()) pedirUrl(true);
        else web.loadUrl(url());
    }

    private String url() {
        return prefs.getString("url", "");
    }

    private boolean esDuenio() {
        return dpm != null && dpm.isDeviceOwnerApp(getPackageName());
    }

    // ---------------------------------------------------------------- navegador

    private void configurarWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);                                   // que el tamaño de letra de Android no agrande la página
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return false;                                 // todo se abre adentro, nunca en Chrome
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) sinConexion();
            }

            @Override
            public void onPageFinished(WebView v, String u) {
                CookieManager.getInstance().flush();
            }
        });
    }

    private void sinConexion() {
        h.removeCallbacks(reintento);
        String u = url().replace("<", "").replace(">", "");
        String html = "<html><head><meta name='viewport' content='width=device-width'></head>"
                + "<body style='margin:0;height:100vh;display:flex;align-items:center;justify-content:center;"
                + "background:#16181d;color:#fff;font-family:sans-serif;text-align:center'><div>"
                + "<h2>Sin conexión con el sistema</h2><p style='color:#aaa'>" + u + "</p>"
                + "<p>Reintentando cada 5 segundos…</p></div></body></html>";
        web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
        h.postDelayed(reintento, 5000);
    }

    // ---------------------------------------------------------------- bloqueo

    /** Si la app es "dueña" del equipo (dpm set-device-owner): bloqueo total. */
    private void prepararDuenio() {
        if (!esDuenio()) return;
        try {
            dpm.setLockTaskPackages(admin, new String[]{getPackageName()});
            if (Build.VERSION.SDK_INT >= 28)
                dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE);   // sin inicio, recientes ni barra
            ComponentName otro = otroInicio();
            if (otro != null) dpm.clearPackagePersistentPreferredActivities(admin, otro.getPackageName());
            dpm.addPersistentPreferredActivity(admin, filtroInicio(), new ComponentName(this, MainActivity.class));
            dpm.setStatusBarDisabled(admin, true);
            dpm.setKeyguardDisabled(admin, true);
        } catch (Exception ignored) {
        }
    }

    private IntentFilter filtroInicio() {
        IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
        f.addCategory(Intent.CATEGORY_HOME);
        f.addCategory(Intent.CATEGORY_DEFAULT);
        return f;
    }

    /** La pantalla de inicio normal de la tablet (la de Samsung). */
    private ComponentName otroInicio() {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_HOME);
        ComponentName elegido = null;
        for (ResolveInfo r : getPackageManager().queryIntentActivities(i, PackageManager.MATCH_ALL)) {
            String p = r.activityInfo.packageName;
            if (p.equals(getPackageName()) || p.equals("com.android.settings")) continue;
            ComponentName c = new ComponentName(p, r.activityInfo.name);
            if (p.equals("com.sec.android.app.launcher")) return c;
            if (elegido == null) elegido = c;
        }
        return elegido;
    }

    /** Sale del kiosco, cierra Planta y deja la tablet como siempre. Al abrir Planta de nuevo se bloquea sola. */
    private void cerrarApp() {
        desbloquear();
        ComponentName otro = otroInicio();
        if (otro != null) {
            if (esDuenio()) {
                try {
                    dpm.addPersistentPreferredActivity(admin, filtroInicio(), otro);
                } catch (Exception ignored) {
                }
            }
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.setComponent(otro);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(i);
            } catch (Exception ignored) {
            }
        }
        desbloqueado = false;
        finishAndRemoveTask();
    }

    private void bloquearTarea() {
        if (desbloqueado) return;
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am != null && am.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE) return;
        try {
            startLockTask();          // dueña: bloqueo total · si no: "fijar app" de Android
        } catch (Exception ignored) {
        }
    }

    private void desbloquear() {
        desbloqueado = true;
        try {
            stopLockTask();
        } catch (Exception ignored) {
        }
        if (esDuenio()) {
            try {
                dpm.setStatusBarDisabled(admin, false);
                dpm.clearPackagePersistentPreferredActivities(admin, getPackageName());
            } catch (Exception ignored) {
            }
        }
    }

    private void bloquear() {
        desbloqueado = false;
        prepararDuenio();
        pantallaCompleta();
        bloquearTarea();
        aviso("Modo kiosco activado");
    }

    private void pantallaCompleta() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        pantallaCompleta();
        h.postDelayed(this::bloquearTarea, 300);
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    public void onWindowFocusChanged(boolean foco) {
        super.onWindowFocusChanged(foco);
        if (foco) pantallaCompleta();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();       // "atrás" navega dentro del sistema; nunca cierra la app
    }

    // ---------------------------------------------------------------- menú oculto

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float lim = 70 * getResources().getDisplayMetrics().density;
            if (e.getX() < lim && e.getY() < lim) {
                long ahora = System.currentTimeMillis();
                if (ahora - primerToque > 3000) {
                    toques = 0;
                    primerToque = ahora;
                }
                if (++toques >= 5) {
                    toques = 0;
                    pedirPin();
                }
            } else {
                toques = 0;
            }
        }
        return super.dispatchTouchEvent(e);
    }

    private void pedirPin() {
        EditText et = campo("PIN", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD, "");
        new AlertDialog.Builder(this)
                .setTitle("Menú del kiosco")
                .setMessage("Ingresá el PIN")
                .setView(caja(et))
                .setPositiveButton("Entrar", (d, w) -> {
                    if (et.getText().toString().equals(prefs.getString("pin", PIN_INICIAL))) menu();
                    else aviso("PIN incorrecto");
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void menu() {
        List<String> ops = new ArrayList<>();
        List<Runnable> acc = new ArrayList<>();
        ops.add("Recargar la página");
        acc.add(() -> web.loadUrl(url()));
        ops.add("Cambiar la dirección del sistema");
        acc.add(() -> pedirUrl(false));
        ops.add("Cambiar el PIN");
        acc.add(this::cambiarPin);
        ops.add("Cerrar Planta y usar la tablet normal");
        acc.add(this::cerrarApp);
        ops.add("Abrir los ajustes de Android");
        acc.add(() -> {
            if (!desbloqueado) desbloquear();
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        });
        if (desbloqueado) {
            ops.add("Volver a bloquear (modo kiosco)");
            acc.add(this::bloquear);
        }
        if (esDuenio()) {
            ops.add("Quitar el bloqueo total (para desinstalar)");
            acc.add(this::quitarDuenio);
        }
        new AlertDialog.Builder(this)
                .setTitle("Kiosco Planta" + (esDuenio() ? " · bloqueo total" : " · fijado"))
                .setItems(ops.toArray(new String[0]), (d, i) -> acc.get(i).run())
                .setNegativeButton("Cerrar", null)
                .show();
    }

    @SuppressWarnings("deprecation")
    private void quitarDuenio() {
        new AlertDialog.Builder(this)
                .setTitle("Quitar el bloqueo total")
                .setMessage("La app deja de ser administradora de la tablet y se puede desinstalar. "
                        + "Para volver a activarlo hay que repetir el comando desde la PC.")
                .setPositiveButton("Quitar", (d, w) -> {
                    desbloquear();
                    try {
                        dpm.setKeyguardDisabled(admin, false);
                        dpm.clearDeviceOwnerApp(getPackageName());
                        aviso("Listo: ya se puede desinstalar");
                    } catch (Exception e) {
                        aviso("No se pudo: " + e.getMessage());
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void pedirUrl(boolean primeraVez) {
        String actual = url().isEmpty() ? "http://192.168.0." : url();
        EditText et = campo("http://192.168.0.10:8080", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, actual);
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("Dirección del sistema")
                .setMessage("La dirección de la PC donde corre Planta (la misma que se abre en el navegador).")
                .setView(caja(et))
                .setPositiveButton("Guardar", (x, w) -> {
                    String u = et.getText().toString().trim();
                    if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://" + u;
                    prefs.edit().putString("url", u).apply();
                    web.clearHistory();
                    web.loadUrl(u);
                    if (primeraVez) pedirPinNuevoSiHaceFalta();
                })
                .setCancelable(!primeraVez)
                .create();
        if (!primeraVez) d.setButton(AlertDialog.BUTTON_NEGATIVE, "Cancelar", (x, w) -> {
        });
        d.show();
    }

    private void pedirPinNuevoSiHaceFalta() {
        if (!prefs.contains("pin")) aviso("PIN del menú oculto: " + PIN_INICIAL + " (cambialo desde el menú)");
    }

    private void cambiarPin() {
        EditText et = campo("PIN nuevo (4 a 8 números)", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD, "");
        new AlertDialog.Builder(this)
                .setTitle("Cambiar el PIN")
                .setView(caja(et))
                .setPositiveButton("Guardar", (d, w) -> {
                    String p = et.getText().toString().trim();
                    if (p.length() < 4 || p.length() > 8) {
                        aviso("El PIN tiene que tener de 4 a 8 números");
                        return;
                    }
                    prefs.edit().putString("pin", p).apply();
                    aviso("PIN cambiado");
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ---------------------------------------------------------------- utilidades

    private EditText campo(String pista, int tipo, String valor) {
        EditText et = new EditText(this);
        et.setHint(pista);
        et.setInputType(tipo);
        et.setSingleLine(true);
        et.setText(valor);
        et.setSelection(et.getText().length());
        return et;
    }

    private View caja(View v) {
        LinearLayout l = new LinearLayout(this);
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        l.setPadding(p, p / 2, p, 0);
        l.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return l;
    }

    private void aviso(String t) {
        Toast.makeText(this, t, Toast.LENGTH_LONG).show();
    }
}
