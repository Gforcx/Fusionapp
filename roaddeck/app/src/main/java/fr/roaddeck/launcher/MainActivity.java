package fr.roaddeck.launcher;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Rect;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.webkit.*;
import java.io.*;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.*;

public class MainActivity extends Activity {
    private WebView web;
    private android.widget.FrameLayout root;
    private String pendingPage;
    private AlertDialog gateConfirmation;
    private Config config;
    private MusicController music;
    private PlayerLibrary library;
    private TuyaClient tuya;
    private final RadioDirectory directory=new RadioDirectory();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newFixedThreadPool(3);
    private final AtomicBoolean weatherBusy=new AtomicBoolean(),gateBusy=new AtomicBoolean(),diagnosticBusy=new AtomicBoolean();
    private boolean ready,visible,gateDialog;
    private volatile boolean bridgeClosed;
    private boolean resumed,autoEntryPending,autoConsumed;
    private long panelVisualSequence;
    private boolean musicEntryPending,settingsOpen,explicitSetup,cockpitReady;
    private final AppCatalogue apps=new AppCatalogue();
    private String pendingAutoMessage;
    private StartupLoadingView startupCover;
    private final Runnable autoStartCheck=this::tryAutomaticSplit;
    private long nextWeatherAttempt,lastGateAt;
    private String lastState="";
    private static final String ORIGIN="https://appassets.androidplatform.net";
    private final Runnable tick=new Runnable(){public void run(){if(!visible)return;
        if(web==null&&startupCover==null&&!autoEntryPending&&!overlaySnapshot().optBoolean("startupPending"))ensureCockpit();
        pushState();refreshWeather(false);emit("wazeState",overlaySnapshot());main.postDelayed(this,1000);}};

    protected boolean isPanelSettings(){return false;}

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);config=new Config(this);music=new MusicController(this,config);tuya=new TuyaClient(config);
        root=new android.widget.FrameLayout(this);
        root.setBackgroundColor(0xff090d19);
        setContentView(root);fullscreen();applyScreenSettings();
        pendingPage=getIntent().getStringExtra("roaddeckPage");
        if(isPanelSettings()&&pendingPage==null)pendingPage="general";
        autoConsumed=state!=null&&state.getBoolean("roaddeckAutoConsumed",false);
        prepareAutomaticEntry(getIntent(),!autoConsumed);
        // Present the native start surface before cold WebView initialization.
        if(startupCover==null)ensureCockpit();
    }
    private void ensureCockpit(){
        if(web!=null||bridgeClosed||isFinishing()||isDestroyed())return;
        web=new WebView(this);web.setBackgroundColor(0xff090d19);
        root.addView(web,0,new android.widget.FrameLayout.LayoutParams(-1,-1));
        WebSettings s=web.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(false);
        s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setSupportMultipleWindows(false);
        s.setMediaPlaybackRequiresUserGesture(true);s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                return r.isForMainFrame()||!(ORIGIN+"/assets/ui/overlay.html?cockpit=1").equals(r.getUrl().toString());
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                Uri u=r.getUrl();
                if("https".equals(u.getScheme())&&"appassets.androidplatform.net".equals(u.getHost())){
                    String path=u.getPath();
                    if(path!=null && path.matches("/assets/ui/[A-Za-z0-9_.-]+"))try{
                        String mime=path.endsWith(".html")?"text/html":path.endsWith(".js")?"application/javascript":path.endsWith(".css")?"text/css":path.endsWith(".webp")?"image/webp":path.endsWith(".png")?"image/png":path.endsWith(".svg")?"image/svg+xml":"application/octet-stream";
                        return new WebResourceResponse(mime,"UTF-8",getAssets().open(path.substring(8)));
                    }catch(IOException ignored){}
                }
                return new WebResourceResponse("text/plain","UTF-8",403,"Forbidden",java.util.Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView v,String url){/* UI sends ready only after its script is loaded. */}
        });
        web.addJavascriptInterface(new Bridge(),"Native");
        fullscreen();applyScreenSettings();web.loadUrl(ORIGIN+"/assets/ui/index.html"+(isPanelSettings()?"?panelSettings=1":""));
    }
    private void fullscreen(){
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
    private void applyScreenSettings(){
        if(config.bool("keepScreen",true))getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    @Override protected void onStart(){
        super.onStart();visible=true;RadioService.dashboard(this,true);main.removeCallbacks(tick);main.post(tick);
        if(!isPanelSettings())SplitScreenService.watchConnection(autoStartCheck);
        if(startupCover==null&&!autoEntryPending&&!overlaySnapshot().optBoolean("startupPending"))ensureCockpit();
        if(isPanelSettings()){SplitScreenService.onPanelState(true,isInMultiWindowMode());reportPanelDrawReady();}
    }
    @Override protected void onStop(){
        RadioService.dashboard(this,false);
        visible=false;apps.cancel();if(library!=null)library.close();SplitScreenService.unwatchConnection(autoStartCheck);main.removeCallbacks(tick);main.removeCallbacks(autoStartCheck);hideStartupCover();
        if(gateConfirmation!=null){gateConfirmation.dismiss();gateConfirmation=null;}gateDialog=false;
        if(isPanelSettings()){panelVisualSequence++;SplitScreenService.onPanelReady(false);}
        if(isPanelSettings()&&!isFinishing()&&!isChangingConfigurations())SplitScreenService.onPanelState(false,isInMultiWindowMode());
        super.onStop();
    }
    private boolean cockpitPaused;
    private final Runnable resumeCockpit=()->{
        if(!resumed||!cockpitPaused||web==null||bridgeClosed)return;
        cockpitPaused=false;
        web.onResume();
    };
    @Override protected void onResume(){
        super.onResume();resumed=true;fullscreen();
        // On return from system settings, let Android restore its render surface
        // and dispatch focus before bringing back WebView animations.
        if(cockpitPaused)main.postDelayed(resumeCockpit,isInMultiWindowMode()?0:650);
        if(!isPanelSettings()&&!settingsOpen)music.onDashboardVisible(this);
        stopService(new Intent(this,OverlayService.class));
        if(isPanelSettings())SplitScreenService.onPanelState(true,isInMultiWindowMode());
        if(ready){
            auxiliarySettings();
            boolean enabled=PlaybackSpectrum.enabled(this);
            emit("spectrumState",obj("enabled",enabled,"message",enabled?"Analyse du son activée sur les appareils compatibles.":"Animation liée à la lecture et à la pause."));
            pushState();emit("wazeState",overlaySnapshot());}
        scheduleAutomaticSplit();
    }
    @Override protected void onPause(){
        resumed=false;
        main.removeCallbacks(autoStartCheck);
        // Pause only this WebView before a full-screen Android settings handoff.
        // Never suspend all WebView timers, which would freeze the split dashboard.
        main.removeCallbacks(resumeCockpit);
        if(web!=null&&!isInMultiWindowMode()&&!cockpitPaused){web.onPause();cockpitPaused=true;}
        super.onPause();
    }
    @Override public void onMultiWindowModeChanged(boolean inMultiWindowMode,android.content.res.Configuration configuration){
        super.onMultiWindowModeChanged(inMultiWindowMode,configuration);
        if(isPanelSettings())SplitScreenService.onPanelState(visible,inMultiWindowMode);
        if(ready)emit("wazeState",overlaySnapshot());
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);setIntent(intent);
        pendingPage=intent.getStringExtra("roaddeckPage");
        prepareAutomaticEntry(intent,true);
        if(startupCover==null)ensureCockpit();
        if(ready)showPendingPage();
        scheduleAutomaticSplit();
    }
    private void showPendingPage(){
        if(!ready||web==null||bridgeClosed||isFinishing()||isDestroyed())return;
        String page=pendingPage;pendingPage=null;
        if(page==null)return;
        if("radioDirectory".equals(page))web.evaluateJavascript("window.RoadDeck.radioDirectory()",null);
        else if(Core.set("general","waze","music","radio","gate","weather","about").contains(page))
            web.evaluateJavascript("window.RoadDeck.openSettings("+JSONObject.quote(page)+")",null);
    }
    private JSONObject settingsForUi() throws JSONException {
        JSONObject settings=config.publicSettings();
        settings.put("audioSpectrum",PlaybackSpectrum.enabled(this));
        if(isPanelSettings()||getIntent().getBooleanExtra("skipWazeAuto",false))settings.put("suppressAutoWaze",true);
        return settings;
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused){
            if(cockpitPaused)main.post(resumeCockpit);
            fullscreen();scheduleAutomaticSplit();
        }}
    @Override public void onBackPressed(){if(startupCover!=null){cancelAutomaticSplit();return;}if(isPanelSettings()&&!ready){finish();return;}if(web!=null)web.evaluateJavascript("window.RoadDeck&&window.RoadDeck.back()",null);}
    @Override protected void onSaveInstanceState(Bundle state){state.putBoolean("roaddeckAutoConsumed",autoConsumed);super.onSaveInstanceState(state);}
    @Override protected void onDestroy(){bridgeClosed=true;apps.cancel();SplitScreenService.unwatchConnection(autoStartCheck);ready=false;hideStartupCover();main.removeCallbacksAndMessages(null);io.shutdownNow();if(web!=null){web.removeJavascriptInterface("Native");web.destroy();web=null;}super.onDestroy();}

    /** Only a new launcher/HOME entry can arm another automatic attempt. */
    private void prepareAutomaticEntry(Intent intent,boolean allow){
        Set<String> categories=intent.getCategories();
        boolean ownEntry=getComponentName().equals(intent.getComponent())&&intent.getData()==null
            &&(intent.getAction()==null||Intent.ACTION_MAIN.equals(intent.getAction()))
            &&(categories==null||categories.isEmpty()||(categories.size()==1&&categories.contains(Intent.CATEGORY_DEFAULT)));
        boolean launcher=ownEntry||(Intent.ACTION_MAIN.equals(intent.getAction())
            &&(intent.hasCategory(Intent.CATEGORY_LAUNCHER)||intent.hasCategory(Intent.CATEGORY_HOME)));
        boolean normal=allow&&!isPanelSettings()&&launcher&&!intent.getBooleanExtra("skipWazeAuto",false)
            &&!intent.hasExtra("roaddeckPage");
        musicEntryPending=normal;
        autoEntryPending=normal&&config.bool("splitAutoStart",true);
        explicitSetup=false;settingsOpen=false;
        if(normal)autoConsumed=false;
        if(autoEntryPending)showStartupCover("Préparation de votre espace de conduite…");
        else hideStartupCover();
    }
    private void scheduleAutomaticSplit(){
        if((!autoEntryPending&&!musicEntryPending)||!visible||!resumed||isFinishing()||isDestroyed())return;
        main.removeCallbacks(autoStartCheck);main.post(autoStartCheck);
    }
    private void tryAutomaticSplit(){
        if(!visible||!resumed||!hasWindowFocus()||isFinishing()||isDestroyed())return;
        if(musicEntryPending){musicEntryPending=false;music.resumeOnStartup(this);}
        if(!autoEntryPending)return;
        if(!config.bool("splitAutoStart",true)){consumeAutomaticEntry();ensureCockpit();return;}
        if(settingsOpen&&!explicitSetup)return;
        // A manually shared task already has a suitable panel. Do not
        // toggle it off when Android finally connects the assistant.
        if(isInMultiWindowMode()){consumeAutomaticEntry();ensureCockpit();return;}
        JSONObject state=overlaySnapshot();
        if(state.optBoolean("requested")){consumeAutomaticEntry();return;}
        if(!installed("com.waze")){
            consumeAutomaticEntry();ensureCockpit();automaticNotice("Installez et ouvrez Waze une première fois, puis relancez RoadDeck.");return;
        }
        if(!SplitScreenService.isConnected()){
            boolean granted=state.optBoolean("accessibilityGranted");
            if(granted&&startupCover!=null){
                // During a cold boot let Android bind. After a short grace period the
                // real controls stay usable; the pending entry still follows onServiceConnected.
                showStartupCover("Connexion à l’assistant RoadDeck…");
                final StartupLoadingView waiting=startupCover;
                main.postDelayed(()->{
                    if(autoEntryPending&&startupCover==waiting&&visible&&!SplitScreenService.isConnected()){
                        presentWaitingPanel();
                    }
                },12000);
            }else{presentWaitingPanel();}
            return;
        }
        autoEntryPending=false;autoConsumed=true;explicitSetup=false;
        showStartupCover("Ouverture de Waze à gauche…");
        boolean accepted=SplitScreenService.begin(this);
        if(!accepted){ensureCockpit();hideStartupCover();automaticNotice(overlaySnapshot().optString("message","L’écran partagé n’a pas pu démarrer."));}
        else awaitStartupHandoff(startupCover);
    }
    private void presentWaitingPanel(){
        ensureCockpit();
        final StartupLoadingView waiting=startupCover;
        if(waiting==null)return;
        if(cockpitReady)finishWaitingPanel(waiting);
        else main.postDelayed(()->finishWaitingPanel(waiting),2200);
    }
    private void finishWaitingPanel(StartupLoadingView waiting){
        if(waiting==null||startupCover!=waiting||web==null||!visible||!autoEntryPending||SplitScreenService.isConnected())return;
        Runnable release=()->{
            if(startupCover==waiting&&visible&&autoEntryPending&&!SplitScreenService.isConnected())hideStartupCover();
        };
        web.postVisualStateCallback(SystemClock.uptimeMillis(),new WebView.VisualStateCallback(){
            @Override public void onComplete(long requestId){if(web!=null)web.postOnAnimation(release);}
        });
        main.postDelayed(release,800);
    }
    private void awaitStartupHandoff(StartupLoadingView expected){
        if(expected==null||startupCover!=expected||bridgeClosed)return;
        JSONObject state=overlaySnapshot();
        if(!visible||state.optBoolean("startupVisible")||!state.optBoolean("startupPending")){
            if(visible&&!state.optBoolean("startupPending")&&!state.optBoolean("active"))ensureCockpit();
            hideStartupCover();return;
        }
        main.postDelayed(()->awaitStartupHandoff(expected),50);
    }
    private void showStartupCover(String stage){
        if(root==null||isPanelSettings())return;
        if(startupCover==null){startupCover=new StartupLoadingView(this,this::cancelAutomaticSplit);root.addView(startupCover,new android.widget.FrameLayout.LayoutParams(-1,-1));}
        startupCover.setStage(stage);
    }
    private void hideStartupCover(){
        if(startupCover==null)return;
        StartupLoadingView old=startupCover;startupCover=null;old.destroy();
        if(root!=null)root.removeView(old);
    }
    private void consumeAutomaticEntry(){autoEntryPending=false;autoConsumed=true;main.removeCallbacks(autoStartCheck);hideStartupCover();}
    private void cancelAutomaticSplit(){MusicController.cancelStartupResume();musicEntryPending=false;consumeAutomaticEntry();ensureCockpit();SplitScreenService.cancelStartup(this);}
    private void automaticNotice(String text){if(ready)toast(text);else pendingAutoMessage=text;}
    private void reportPanelDrawReady(){
        if(!isPanelSettings()||!ready||!visible||web==null)return;
        final long sequence=++panelVisualSequence;
        main.post(()->{if(web==null||!visible||!ready||sequence!=panelVisualSequence)return;
            web.postVisualStateCallback(sequence,new WebView.VisualStateCallback(){
                @Override public void onComplete(long requestId){if(visible&&ready&&requestId==panelVisualSequence)SplitScreenService.onPanelReady(true);}
            });
        });
    }

    private final class Bridge {
        @JavascriptInterface public void post(String message){
            if(bridgeClosed||message==null||message.length()>524288)return;
            main.post(()->{
                // A JS callback can arrive after onDestroy has cleared the Handler.
                if(bridgeClosed||web==null||isFinishing()||isDestroyed())return;
                try{handle(new JSONObject(message));}catch(Exception e){error(e);}
            });
        }
    }
    private JSONObject obj(Object... fields){
        JSONObject j=new JSONObject();try{for(int i=0;i<fields.length;i+=2)j.put((String)fields[i],fields[i+1]);}catch(JSONException e){throw new IllegalArgumentException(e);}return j;
    }
    private void emit(String type,Object data){
        if(isDestroyed())return;
        main.post(()->{if(ready&&web!=null&&!isDestroyed())web.evaluateJavascript("window.RoadDeck.receive("+obj("type",type,"data",data).toString()+")",null);});
    }
    private void error(Exception e){emit("error",obj("message",e.getMessage()==null?e.getClass().getSimpleName():e.getMessage()));}
    private void toast(String text){emit("notice",obj("message",text));}
    private void handle(JSONObject command) throws Exception {
        String type=command.optString("type");JSONObject d=command.optJSONObject("data");if(d==null)d=new JSONObject();
        final JSONObject data=d;
        switch(type){
            case "ready": ready=true;auxiliarySettings();emit("settings",settingsForUi());emit("favorites",config.favorites());emit("weather",config.weather());emit("diagnostics",diagnostics());pushState();emit("wazeState",overlaySnapshot());main.postDelayed(this::showPendingPage,100);reportPanelDrawReady();if(pendingAutoMessage!=null){toast(pendingAutoMessage);pendingAutoMessage=null;}break;
            case "cockpitReady":cockpitReady=true;finishWaitingPanel(startupCover);break;
            case "settingsVisibility":
                settingsOpen=d.optBoolean("open");
                if(settingsOpen){
                    emit("bootHealth",BootSupport.status(this,music));
                    if(MusicController.startupPending())MusicController.cancelStartupResume();
                }else if(!isPanelSettings()){
                    music.onDashboardVisible(this);scheduleAutomaticSplit();
                }
                break;
            case "saveSettings": config.save(d);RadioService.refreshDashboard(this);
                if(d.has("musicPackage"))music.onPlayerChosen();
                if(!config.bool("musicAutoResume",true))MusicController.cancelStartupResume();
                if(!config.bool("splitAutoStart",true))consumeAutomaticEntry();SplitScreenService.settingsChanged();applyScreenSettings();nextWeatherAttempt=0;emit("settings",config.publicSettings());emit("saved",obj("message","Réglages enregistrés sur cet appareil"));pushState();break;
            case "openWaze": openWaze(d);break;
            case "permissions": musicPermissionHelp();break;
            case "powerSettings": if(visible&&!BootSupport.openPowerSettings(this))toast("Ouvrez Batterie dans les réglages Android.");break;
            case "bootStatus": emit("bootHealth",BootSupport.status(this,music));break;
            case "appInfo": startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));break;
            case "spectrum":
                if(visible&&!isFinishing()){
                    if(PlaybackSpectrum.enabled(this))changeSpectrum(false);
                    else if(PlaybackSpectrum.granted(this))changeSpectrum(true);
                    else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},56);
                }
                break;
            case "notificationAccess": startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));break;
            case "wazeSetup": requestSplitSetup();break;
            case "wazeClose": SplitScreenService.closePair(this);emit("wazeState",overlaySnapshot());break;
            case "framePreview": SplitScreenService.previewFrame(this);emit("wazeState",overlaySnapshot());break;
            case "systemBars": SplitScreenService.revealSystemBars(this);emit("wazeState",overlaySnapshot());break;
            case "closePanelSettings": if(isPanelSettings())finish();break;
            case "wazeBack": toast("Utilisez le bouton Retour d’Android dans Waze.");break;
            case "wazeLayout": case "overlay": break; // Legacy UI commands do not control Waze's window.
            case "notificationPermission": if(Build.VERSION.SDK_INT>=33)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},7);break;
            case "defaultLauncher": startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));break;
            case "androidSettings": startActivity(new Intent(Settings.ACTION_SETTINGS));break;
            case "wifiSettings": startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));break;
            case "bluetoothSettings": startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));break;
            case "diagnostics": emit("diagnostics",diagnostics());break;
            case "copyDiagnostics": copyDiagnostics();break;
            case "apps": listApps(d.optString("purpose","open"));break;
            case "setHiddenApps":config.saveHiddenApps(d.getJSONArray("items"));break;
            case "appDrawer": apps.request(this,io,d.optInt("request"),this::emit);break;
            case "mediaLibrary":
                if(visible){if(library==null)library=new PlayerLibrary(this,music,this::emit);library.handle(d);}
                break;
            case "appearance":
                config.appearance(d);
                emit("appearance",d);
                break;
            case "keyboardSettings":
                if(visible)startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));break;
            case "keyboardPicker":
                if(visible)getSystemService(android.view.inputmethod.InputMethodManager.class).showInputMethodPicker();break;
            case "speedWarnings":
                if(visible){
                    if(speedEnabled())changeSpeed(false);
                    else new AlertDialog.Builder(this).setTitle("Alerte visuelle de vitesse")
                        .setMessage("Avec votre accord, RoadDeck compare localement la vitesse GPS à la limitation OpenStreetMap quand le panneau est affiché. Seule la zone approximative à charger est envoyée à overpass.private.coffee. La vitesse n’est pas envoyée. Les données peuvent manquer ou être erronées. Les panneaux routiers font foi.")
                        .setNegativeButton("Annuler",null)
                        .setPositiveButton("Activer",(dialog,which)->{
                            if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED)changeSpeed(true);
                            else requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION},57);
                        }).show();
                }
                break;
            case "musicPlayers":apps.players(this,io,d.optInt("request"),this::emit,d.optBoolean("all"));break;
            case "selectPlayer":
                if(library!=null)library.close();
                if(!visible||isFinishing()||isDestroyed())break;
                try{AppCatalogue.selectPlayer(this,config,music,d.optString("package"));}
                finally{emit("settings",settingsForUi());pushState();}
                break;
            case "openApp":
                String pkg=d.optString("package");
                if("com.waze".equals(pkg))openWaze(d);
                else {if(music.isMusicPlayer(pkg))MusicController.cancelStartupResume();AppCatalogue.launch(this,pkg,d.optString("component"));}break;
            case "openMusic": MusicController.cancelStartupResume();if(RadioService.instance!=null)RadioService.instance.pause();
                AppCatalogue.launch(this,music.targetPackage(),null);break;
            case "media":
                String action=d.optString("action");
                if((action.equals("toggle")||action.equals("play"))&&RadioService.instance!=null)RadioService.instance.pause();
                if(!music.control(action,d.optLong("position"))) {
                    if(!(action.equals("toggle")||action.equals("play"))||!music.requestPlay(this))toast(music.unavailableMessage());
                }
                pushState();break;
            case "radioSearch":
                io.execute(()->{try{emit("radioResults",obj("request",data.optInt("request"),"stations",directory.search(data.optString("query"),data.optBoolean("franceOnly",true))));}catch(Exception e){emit("radioResults",obj("request",data.optInt("request"),"stations",new JSONArray(),"error",e.getMessage()));}});break;
            case "radioPlay": MusicController.cancelStartupResume();startRadio(d);break;
            case "radioControl": MusicController.cancelStartupResume();
                if("stop".equals(d.optString("action"))){RadioService.stopRadio(this);}
                else if(RadioService.instance!=null){if(RadioService.instance.snapshot().optBoolean("wanted")){if(!"play".equals(data.optString("action")))RadioService.instance.pause();}else{music.control("pause",0);RadioService.instance.resume();}}
                else startRadio(config.lastStation());
                break;
            case "favorite": config.favorite(d);emit("favorites",config.favorites());break;
            case "gate": openGate();break;
            case "openTuya":
                if(installed("com.tuya.smart"))launchPackage("com.tuya.smart");else launchPackage("com.tuya.smartlife");break;
            case "tuyaTest":
                io.execute(()->{try{JSONArray raw=tuya.scenes(),clean=new JSONArray();for(int i=0;i<raw.length();i++){JSONObject s=raw.getJSONObject(i);clean.put(obj("name",s.optString("name","Scène"),"id",s.optString("scene_id",s.optString("id"))));}emit("tuyaScenes",clean);}catch(Exception e){error(e);}});break;
            case "cities":
                io.execute(()->{try{emit("cities",obj("request",data.optInt("request"),"items",WeatherClient.cities(data.optString("query"))));}catch(Exception e){error(e);}});break;
            case "weatherRefresh": nextWeatherAttempt=0;refreshWeather(true);break;
            default:throw new IllegalArgumentException("Commande inconnue");
        }
    }
    private boolean speedEnabled(){
        return getSharedPreferences("roaddeck",0).getBoolean("speedWarnings",false)
            &&checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
    }
    private void changeSpeed(boolean yes){
        getSharedPreferences("roaddeck",0).edit().putBoolean("speedWarnings",yes).apply();
        auxiliarySettings();
        if(!yes)toast(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED?
                "Alerte désactivée.":"Alerte désactivée. La position précise est nécessaire.");
    }
    private void auxiliarySettings(){
        emit("bootHealth",BootSupport.status(this,music));
        ComponentName keyboard=new ComponentName(this,RoadKeysService.class);
        boolean enabled=false,chosen=false;
        try{
            for(android.view.inputmethod.InputMethodInfo info:getSystemService(android.view.inputmethod.InputMethodManager.class).getEnabledInputMethodList())
                if(keyboard.equals(info.getComponent()))enabled=true;
            String value=Settings.Secure.getString(getContentResolver(),Settings.Secure.DEFAULT_INPUT_METHOD);
            chosen=value!=null&&keyboard.equals(ComponentName.unflattenFromString(value));
        }catch(RuntimeException ignored){}
        emit("auxiliary",obj("speed",speedEnabled(),"keyboard",chosen?2:enabled?1:0));
    }
    private void changeSpectrum(boolean enabled){
        PlaybackSpectrum.enable(this,enabled);
        emit("spectrumState",obj("enabled",enabled,"message",enabled?
            "Analyse du son activée sur les appareils compatibles.":"Animation liée à la lecture et à la pause."));
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==57)changeSpeed(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED);
        if(code==56)changeSpectrum(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED&&PlaybackSpectrum.granted(this));
    }
    private boolean installed(String pkg){return getPackageManager().getLaunchIntentForPackage(pkg)!=null;}
    private void launchPackage(String pkg) throws Exception {
        if("com.waze".equals(pkg)){web.evaluateJavascript("window.RoadDeck.openWaze()",null);return;}
        if(!pkg.matches("[A-Za-z0-9_.]{1,200}"))throw new IllegalArgumentException("Application invalide");
        Intent intent=getPackageManager().getLaunchIntentForPackage(pkg);
        if(intent==null)throw new Exception("Application non installée : "+pkg);
        startActivity(intent);
    }
    private void listApps(String purpose){
        io.execute(()->{try{
            List<ResolveInfo> apps=getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0);
            Collator col=Collator.getInstance(Locale.FRANCE);apps.sort((a,b)->col.compare(a.loadLabel(getPackageManager()).toString(),b.loadLabel(getPackageManager()).toString()));
            JSONArray result=new JSONArray();Set<String> seen=new HashSet<>();
            for(ResolveInfo info:apps){String pkg=info.activityInfo.packageName;if(pkg.equals(getPackageName())||!seen.add(pkg))continue;result.put(obj("name",info.loadLabel(getPackageManager()).toString(),"package",pkg));}
            emit("apps",obj("purpose",purpose,"items",result));
        }catch(Exception e){error(e);}});
    }
    private JSONObject overlaySnapshot(){
        JSONObject snapshot=SplitScreenService.snapshot(this);
        try{snapshot.put("manualPanel",!isPanelSettings() && isInMultiWindowMode()
                && !snapshot.optBoolean("requested")&&!snapshot.optBoolean("startupPending"));}catch(JSONException ignored){}
        return snapshot;
    }
    private void requestSplitSetup(){
        stopService(new Intent(this,OverlayService.class));
        JSONObject state=overlaySnapshot();
        if(state.optBoolean("serviceConnected",SplitScreenService.isConnected())){
            if("unavailable".equals(state.optString("splitActionAvailability")))
                toast("Le service RoadDeck est connecté, mais Android ne lui propose pas actuellement la commande d’écran partagé.");
            else toast("Le service RoadDeck est connecté. Appuyez sur Ouvrir Waze.");
            return;
        }
        if(state.optBoolean("accessibilityGranted")){
            toast("Accès déjà accordé. Connexion du service en attente.");
            if(!isPanelSettings()&&config.bool("splitAutoStart",true)) {
                explicitSetup=true;autoEntryPending=true;scheduleAutomaticSplit();
            }
            return;
        }
        // Only a deliberate tap can open the Android settings. An active
        // grant is never toggled off and back on to try to recover a binding.
        explicitSetup=true;
        if(!isPanelSettings()&&config.bool("splitAutoStart",true))autoEntryPending=true;
        try{startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}
        catch(RuntimeException error){toast("Ouvrez les réglages Android → Accessibilité → RoadDeck.");}
    }
    private void openWaze(JSONObject data) throws Exception {
        stopService(new Intent(this,OverlayService.class));
        if(!visible)throw new Exception("Revenez dans RoadDeck pour lancer Waze et le panneau.");
        if(!installed("com.waze"))throw new Exception("Installez et ouvrez Waze une première fois avant de lancer l’écran partagé.");
        if(!SplitScreenService.isConnected()){
            if(data.optBoolean("automatic",false))toast(overlaySnapshot().optBoolean("accessibilityGranted")
                ?"RoadDeck est autorisé mais son service n’est pas connecté. Consultez Réglages → Waze ou copiez le diagnostic dans Informations."
                :"Activez d’abord l’assistant écran partagé dans Réglages → Waze.");
            else requestSplitSetup();
            return;
        }
        consumeAutomaticEntry();
        boolean started=SplitScreenService.begin(this);
        if(started&&isPanelSettings()&&SplitScreenService.snapshot(this).optBoolean("active"))finish();
        emit("wazeState",overlaySnapshot());
        if(!started)toast(overlaySnapshot().optString("message","L’écran partagé n’a pas pu démarrer."));
    }
    private void musicPermissionHelp(){
        if(music.authorized()){
            music.reconnectIfGranted();emit("bootHealth",BootSupport.status(this,music));
            toast(MediaAccessService.connected?"Commandes musicales déjà connectées.":"Accès déjà accordé. Reconnexion demandée à Android.");
            return;
        }
        if(Build.VERSION.SDK_INT<33){
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));return;
        }
        new AlertDialog.Builder(this).setTitle("Commandes musicales : accès aux notifications")
            .setMessage("Android peut bloquer ce droit pour une APK installée manuellement.\n\n1. Ouvrez Infos de l’appli.\n2. Menu ⋮ > Autoriser les paramètres restreints (ou option en bas de la page). Confirmez avec votre code.\n3. Revenez ici, puis Accès aux notifications et activez RoadDeck.\n\nCe droit peut donner accès à des notifications sensibles. Il est facultatif et ne sert pas à intégrer Waze.")
            .setNegativeButton("Annuler",null)
            .setNeutralButton("Infos de l’appli",(d,w)->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))))
            .setPositiveButton("Accès aux notifications",(d,w)->startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))).show();
    }
    private void startRadio(JSONObject station) throws Exception {
        Core.streamUrl(station.optString("url"));music.control("pause",0);
        Intent intent=new Intent(this,RadioService.class).setAction("play").putExtra("station",station.toString());
        startForegroundService(intent);
        String uuid=station.optString("uuid");if(!uuid.isEmpty())io.execute(()->directory.click(uuid));
    }
    private void pushState(){
        if(!ready)return;
        try{
            JSONObject radio=RadioService.dashboardSnapshot(this);
            JSONObject state=obj("music",music.snapshot(),"radio",radio,"online",online());
            String serialized=state.toString();if(!serialized.equals(lastState)){lastState=serialized;emit("state",state);}
        }catch(Exception e){error(e);}
    }
    private boolean online(){
        ConnectivityManager cm=getSystemService(ConnectivityManager.class);Network network=cm.getActiveNetwork();
        NetworkCapabilities c=network==null?null:cm.getNetworkCapabilities(network);
        return c!=null&&c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)&&c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }
    private JSONObject diagnostics(){
        JSONObject panel=overlaySnapshot();
        return obj("android",Build.VERSION.RELEASE,"sdk",Build.VERSION.SDK_INT,"device",Build.MANUFACTURER+" "+Build.MODEL,
            "width",getResources().getDisplayMetrics().widthPixels,"height",getResources().getDisplayMetrics().heightPixels,
            "wazeInstalled",installed("com.waze"),"wazePanel",panel,"accessibilityGranted",panel.optBoolean("accessibilityGranted"),
            "accessibilityConnected",panel.optBoolean("serviceConnected",SplitScreenService.isConnected()),"diagnosticReportAvailable",true,"multiWindow",isInMultiWindowMode(),
            "musicAccess",music.authorized(),"musicListenerConnected",MediaAccessService.connected,
            "bootHealth",BootSupport.status(this,music),
            "tuyaInstalled",installed("com.tuya.smart")||installed("com.tuya.smartlife"),"online",online());
    }
    private void copyDiagnostics(){
        if(!visible||isFinishing()||isDestroyed()||!diagnosticBusy.compareAndSet(false,true))return;
        JSONObject screen=diagnostics();
        toast("Préparation du rapport local…");
        io.execute(()->{
            try{
                String report=Diagnostics.report(getApplicationContext(),screen);
                main.post(()->{
                    try{
                        if(!visible||isFinishing()||isDestroyed())return;
                        ClipboardManager clipboard=getSystemService(ClipboardManager.class);
                        if(clipboard==null)throw new IllegalStateException("Presse-papiers indisponible");
                        clipboard.setPrimaryClip(ClipData.newPlainText("Diagnostic RoadDeck",report));
                        JSONObject updated=diagnostics();updated.put("diagnosticReport",report);
                        emit("diagnostics",updated);toast("Rapport copié. Vous pouvez le coller dans votre message.");
                    }catch(Exception error){error(error);}
                    finally{diagnosticBusy.set(false);}
                });
            }catch(Exception error){diagnosticBusy.set(false);error(error);}
        });
    }
    private void refreshWeather(boolean force){
        if(!ready||weatherBusy.get()||(!force&&System.currentTimeMillis()<nextWeatherAttempt))return;
        try{
            JSONObject cfg=config.publicSettings();if(cfg.optString("weatherLat").isEmpty()||cfg.optString("weatherLon").isEmpty())return;
            JSONObject cached=config.weather();long now=System.currentTimeMillis();
            boolean same=cfg.optString("weatherLat").equals(cached.optString("lat"))&&cfg.optString("weatherLon").equals(cached.optString("lon"));
            if(!force&&same&&now-cached.optLong("updatedAt")<900000){nextWeatherAttempt=cached.optLong("updatedAt")+900000;return;}
            if(!weatherBusy.compareAndSet(false,true))return;nextWeatherAttempt=now+300000;
            io.execute(()->{try{
                JSONObject result=WeatherClient.current(cfg);
                JSONObject current=config.publicSettings();
                if(current.optString("weatherLat").equals(cfg.optString("weatherLat"))&&current.optString("weatherLon").equals(cfg.optString("weatherLon"))){config.cacheWeather(result);nextWeatherAttempt=System.currentTimeMillis()+900000;emit("weather",result);}
            }catch(Exception e){JSONObject cache=config.weather();try{cache.put("error",e.getMessage());emit("weather",cache);}catch(Exception ignored){}}finally{weatherBusy.set(false);}});
        }catch(Exception e){error(e);}
    }
    private void openGate(){
        if(!visible||gateBusy.get()||gateDialog)return;
        if(SystemClock.elapsedRealtime()-lastGateAt<3000){toast("Commande déjà envoyée. Vérifier le portail.");return;}
        if(config.bool("gateConfirm",true)){
            gateDialog=true;
            gateConfirmation=new AlertDialog.Builder(this).setTitle("Commander le portail ?")
                .setMessage("Exécuter la scène Tuya configurée. Vérifier que personne ne se trouve dans la zone de mouvement.")
                .setNegativeButton("Annuler",null).setPositiveButton("Envoyer",(dialog,which)->triggerGate())
                .setOnDismissListener(dialog->{gateDialog=false;gateConfirmation=null;}).show();
        }else triggerGate();
    }
    private void triggerGate(){
        if(!visible)return;
        if(!gateBusy.compareAndSet(false,true))return;
        lastGateAt=SystemClock.elapsedRealtime();emit("gateState",obj("busy",true,"message","Envoi à Tuya…"));
        io.execute(()->{try{
            tuya.trigger();emit("gateState",obj("busy",false,"message","Commande acceptée par Tuya. Position du portail non vérifiée."));
        }catch(Exception e){emit("gateState",obj("busy",false,"error",true,"message",e.getMessage()));}finally{gateBusy.set(false);}});
    }
}
