'use strict';
(() => {
    const $ = id => document.getElementById(id);
    function setText(id, value) {
        const node = $(id), text = String(value);
        if (node.textContent !== text) node.textContent = text;
    }
    function replaceContents(parent, child) {
        while (parent.firstChild) parent.removeChild(parent.firstChild);
        if (child) parent.appendChild(child);
    }
    const native = !!(window.Native && typeof window.Native.post === 'function');
    const panelSettings = /(?:^|[?&])panelSettings=1(?:&|$)/.test(window.location ? window.location.search : '');
    const state = {
        overlay: '', section: 'general', pickerReturn: null,
        settings: {musicPackage:'com.spotify.music',musicName:'Spotify',musicAutoResume:true,wazeMode:'split',splitAutoStart:true,splitCoverBars:true,splitFrame:true,
            frameLeft:12,frameTop:12,frameRight:12,frameBottom:12,
            keepScreen:true,gateConfirm:true,radioPreload:true,radioBuffer:15,tuyaEndpoint:'https://openapi.tuyaeu.com',
            tuyaHome:'',tuyaScene:''},
        waze: {}, music: {}, radio: {}, favorites: [], weather: {}, radioRequest: 0, cityRequest: 0,
        initialized: false, toastTimer: 0
    };
    function send(type, data = {}) {
        if (!native) { notify('Aperçu uniquement. Cette commande nécessite l’application Android.'); return false; }
        window.Native.post(JSON.stringify({type, data})); return true;
    }
    function notify(message, error = false) {
        clearTimeout(state.toastTimer);
        $('toast').textContent = String(message || 'Une erreur est survenue.');
        $('toast').classList.toggle('error', error); $('toast').hidden = false;
        state.toastTimer = setTimeout(() => {$('toast').hidden = true;}, error ? 8500 : 4800);
    }
    function layout() {
        const stage = $('stage');
        stage.classList.toggle('panel-settings',panelSettings);
        if(panelSettings) {
            stage.style.transform='none';stage.style.left='0px';stage.style.top='0px';
            stage.style.width='100%';stage.style.height='100%';return;
        }
        const scale = Math.min(innerWidth / 1648, innerHeight / 928);
        stage.style.transform = `scale(${scale})`;
        stage.style.left = `${(innerWidth - 1648 * scale) / 2}px`;
        stage.style.top = `${(innerHeight - 928 * scale) / 2}px`;
    }
    // The local iframe is the actual compact panel. It gets a constrained
    // subset of the native state without registering a second native bridge.
    function panel(){
        if(panelSettings)return null;
        const frame=$('cockpitPanel');
        return frame.contentWindow && frame.contentWindow.RoadDeckOverlay;
    }
    function relay(type,data){
        const target=panel();if(target)target.receive({type,data});
    }
    function panelPreferences(){
        const s=state.settings;
        return {theme:s.theme,palette:s.palette,motion:s.motion,musicPackage:s.musicPackage,musicName:s.musicName,splitFrame:s.splitFrame,radioBuffer:s.radioBuffer,weatherCity:s.weatherCity,hiddenApps:s.hiddenApps};
    }
    function syncPanel(){
        relay('settings',panelPreferences());relay('favorites',state.favorites);
        relay('weather',state.weather);relay('state',{music:state.music,radio:state.radio});
        relay('wazeState',state.waze);
    }
    function cockpitCommand(type,data={}){
        if(panelSettings)return;
        switch(type){
            case 'ready':if(panel()){syncPanel();send('cockpitReady');}break;
            case 'settings':
                if(data.page==='radioDirectory')radioDirectory();
                else openSettings(['waze','general','music','weather','gate'].includes(data.page)?data.page:'general');
                break;
            case 'radioStep':stepStation(data.direction===-1?-1:1);break;
            case 'radioControl':if(state.radio.url)send('radioControl',data);else radioDirectory();break;
            case 'favorites':relay('favorites',state.favorites);break;
            case 'setHiddenApps':
                if(Array.isArray(data.items)){
                    state.settings.hiddenApps=data.items.slice();
                    send('setHiddenApps',{items:state.settings.hiddenApps});
                }
                break;
            case 'mediaLibrary':case 'musicPlayers':case 'selectPlayer':case 'appDrawer':case 'openApp':
            case 'wazeSetup':case 'openMusic':case 'media':case 'gate':case 'favorite':
            case 'radioPlay':case 'androidSettings':send(type,data);break;
        }
    }
    function notifySettings(open){
        if(native&&!panelSettings)send('settingsVisibility',{open});
    }
    function fillSettings() {
        const form=$('settingsForm');
        for(const input of form.querySelectorAll('[name]')) {
            if(input.name==='wazeMode') {input.value='split';continue;}
            if(input.name==='tuyaSecret') {input.value=''; input.placeholder=state.settings.hasSecret?'Secret enregistré — laisser vide pour conserver':'À renseigner uniquement sur l’appareil';continue;}
            if(input.type==='checkbox')input.checked=!!state.settings[input.name];
            else input.value=state.settings[input.name] === undefined?'':String(state.settings[input.name]);
        }
        setText('spectrumToggle',state.settings.audioSpectrum?'Désactiver le spectre audio':'Activer le spectre audio');
        setText('spectrumInfo',state.settings.audioSpectrum?'Analyse du son activée sur les appareils compatibles.':'Animation liée à la lecture et à la pause.');
        $('selectedMusic').textContent=state.settings.musicName||state.settings.musicPackage||'Aucune';
    }
    function saveSettings(extra = {}) {
        const form=$('settingsForm'); if(!form.checkValidity()){form.reportValidity();return false;}
        const values={};
        for(const input of form.querySelectorAll('[name]')) {
            if(input.name==='tuyaSecret'&&!input.value.trim())continue;
            values[input.name]=input.type==='checkbox'?input.checked:input.type==='number'||input.name==='radioBuffer'?Number(input.value):input.value.trim();
        }
        Object.assign(values,extra);
        values.wazeMode='split';
        if(native)send('saveSettings',values);
        else {
            delete values.tuyaSecret; delete values.clearSecret;
            Object.assign(state.settings,values);fillSettings();relay('settings',panelPreferences());
            $('saveStatus').textContent='Aperçu uniquement — rien transmis ni enregistré sur Android';
            notify('Réglages d’aperçu uniquement. Aucun compte n’a été connecté.');
        }
        return true;
    }
    function openSettings(section='general') {
        const wasSettings=state.overlay==='settings';state.overlay='settings';state.section=section;notifySettings(true);
        $('overlay').hidden=false;$('dialogTitle').textContent='Réglages';$('settingsLayout').hidden=false;$('picker').hidden=true;
        if(!wasSettings)fillSettings();
        for(const page of document.querySelectorAll('[data-page]'))page.hidden=page.dataset.page!==section;
        for(const btn of document.querySelectorAll('[data-section]'))btn.classList.toggle('active',btn.dataset.section===section);
        document.querySelector('.settings-content').scrollTop=0;
        if(window.RoadDeckThemes&&section!=='interface')window.RoadDeckThemes.cancel();
        if(section==='about'&&native)send('diagnostics');
    }
    function closeOverlay() {
        if(window.RoadDeckThemes&&window.RoadDeckThemes.cancel())return;
        state.radioRequest++;state.cityRequest++;
        if(panelSettings) {
            if(state.overlay&&state.overlay!=='settings') {openSettings(state.pickerReturn||state.section||'general');return;}
            send('closePanelSettings');return;
        }
        const wasOpen=!!state.overlay;$('overlay').hidden=true;state.overlay='';if(wasOpen)notifySettings(false);
    }
    function showPicker(title,mode) {
        state.overlay=mode;notifySettings(true);$('overlay').hidden=false;$('dialogTitle').textContent=title;
        $('settingsLayout').hidden=true;$('picker').hidden=false;
        $('radioSearchControls').hidden=mode!=='radio';$('manualRadioForm').hidden=true;
        replaceContents($('pickerResults'));
    }
    function empty(container,text) {const el=document.createElement('div');el.className='empty';el.textContent=text;replaceContents(container,el);}
    function resultButton(title,subtitle,callback) {
        const b=document.createElement('button');b.type='button';
        const a=document.createElement('span');a.textContent=title;
        const c=document.createElement('small');c.textContent=subtitle||'';
        b.append(a,c);b.addEventListener('click',callback);return b;
    }
    function chooseApps(purpose='open') {
        state.pickerReturn=state.overlay==='settings'?state.section:null;
        showPicker(purpose==='music'?'Choisir l’application musicale':'Applications installées','apps');
        empty($('pickerResults'),native?'Chargement des applications…':'Liste des applications disponible sur Android.');
        if(native)send('apps',{purpose});
    }
    function showApps(data) {
        if(state.overlay!=='apps')return;
        const list=$('pickerResults');replaceContents(list);
        for(const app of data.items||[])list.append(resultButton(app.name,app.package,()=>{
            if(data.purpose==='music') {
                const back=state.pickerReturn;
                Object.assign(state.settings,{musicPackage:app.package,musicName:app.name});
                saveSettings({musicPackage:app.package,musicName:app.name});
                if(back)openSettings(back);else closeOverlay();
                relay('settings',panelPreferences());
            }else {
                const launch={package:app.package};
                if(app.component)launch.component=app.component;
                send('openApp',launch);closeOverlay();
            }
        }));
        if(!list.children.length)empty(list,'Aucune application trouvée.');
    }
    function radioDirectory() {
        state.pickerReturn=state.overlay==='settings'?state.section:(panelSettings?'radio':null);
        showPicker('Radio Internet','radio');
        if(state.favorites.length)showStations(state.favorites,true);
        else empty($('pickerResults'),'Recherchez une station ou ajoutez son adresse de flux.');
    }
    function searchRadio() {
        const request=++state.radioRequest;
        empty($('pickerResults'),native?'Recherche dans Radio Browser…':'La recherche Internet fonctionne dans l’application Android.');
        if(native)send('radioSearch',{query:$('radioQuery').value,franceOnly:$('franceOnly').checked,request});
    }
    function showStations(stations,favorites=false) {
        const list=$('pickerResults');replaceContents(list);
        for(const station of stations) {
            const description=favorites?'Favori':`${station.codec||'Audio'}${station.bitrate?' · '+station.bitrate+' kb/s':''}${station.hls?' · HLS':''}`;
            list.append(resultButton(station.name,description,()=>{
                if(send('radioPlay',station)){relay('showRadio',{});closeOverlay();}
            }));
        }
        if(!list.children.length)empty(list,favorites?'Aucun favori. Touchez le cœur pendant l’écoute d’une station.':'Aucune station trouvée. Essayez un autre nom ou désactivez le filtre France.');
    }
    function openWaze(automatic=false) {send('openWaze',{automatic:automatic===true});}
    function bootHealth(data){
        function line(id,ok,text){
            $(id).dataset.state=ok?'ready':'check';
            setText(id+'Text',text);
        }
        line('bootSplit',data.connected,data.connected?'Connecté':data.split?'Autorisé · connexion en attente':data.hadSplit?'Désactivé dans Android':'Activer dans Android');
        line('bootMusic',data.listening,data.listening?'Connectées':data.music?'Autorisées · en attente':data.hadMusic?'Accès retiré dans Android':'Autoriser les commandes');
        line('bootHome',data.home,data.home?'RoadDeck par défaut':'Choisir RoadDeck');
        line('bootBattery',data.unrestricted&&!data.restricted,data.restricted?'Arrière-plan restreint':data.unrestricted?'Sans optimisation':'Gérer l’optimisation');
        $('bootHistory').hidden=!data.observed;
        if(data.observed)setText('bootHistory',(data.update?'Dernière mise à jour':'Dernier démarrage')+' · '+new Date(data.observed).toLocaleString('fr-FR')+
            ' · Accès détectés à cet instant · écran partagé '+(data.startSplit?'oui':'non')+' · commandes musicales '+(data.startMusic?'oui':'non'));
    }
    function renderWaze() {
        document.body.classList.toggle('manual-panel',state.waze.manualPanel===true);

        const message=state.waze.message||(state.waze.accessibilityGranted?'Assistant activé. Affichez Waze à gauche.':'Activez l’assistant d’écran partagé dans les réglages.');
        setText('wazeHint',message);
        setText('wazeSetupStatus',message);
        const needsSetup=state.waze.serviceConnected===false&&!state.waze.requested;
        $('setupAssistant').hidden=!needsSetup;
        setText('launchWaze',needsSetup?'Accès au démarrage':'Afficher Waze à gauche');
        setText('setupAssistant',state.waze.accessibilityGranted?'Vérifier l’assistant':'Activer l’assistant');
        relay('wazeState',state.waze);
        setText('frameStatus',typeof state.waze.frameStatus==='string'&&state.waze.frameStatus.trim()?state.waze.frameStatus:'Habillage : état non déterminé.');
        setText('barMaskStatus',typeof state.waze.barMaskStatus==='string'&&state.waze.barMaskStatus.trim()?state.waze.barMaskStatus:'Barres Android : état non déterminé.');
    }
    function stepStation(direction) {
        const favorites=state.favorites;
        if(!favorites.length){notify('Ajoutez des radios aux favoris pour passer de l’une à l’autre.');return;}
        let i=favorites.findIndex(s=>s.url===state.radio.url);if(i<0)i=direction>0?-1:0;
        send('radioPlay',favorites[(i+direction+favorites.length)%favorites.length]);
    }
    const actions={
        settings:()=>openSettings(),navigationSettings:()=>openSettings('waze'),
        close:closeOverlay,waze:()=>state.waze.serviceConnected===false&&!state.waze.requested?openSettings('general'):openWaze(false),apps:()=>chooseApps('open'),chooseMusic:()=>chooseApps('music'),
        gate:()=>send('gate'),radioDirectory,searchRadio,
        showFavorites:()=>showStations(state.favorites,true),
        manualRadio:()=>{$('manualRadioForm').hidden=!$('manualRadioForm').hidden;},
        playManual:()=>{
            const url=$('manualUrl').value.trim(),name=$('manualName').value.trim()||'Ma radio';
            try{const parsed=new URL(url);if(!['http:','https:'].includes(parsed.protocol)||parsed.username||parsed.password)throw new Error();}
            catch(e){notify('Saisissez une adresse de flux http(s), sans identifiants.',true);return;}
            if(send('radioPlay',{url,name,hls:/\.m3u8(?:\?|$)/i.test(url)})){relay('showRadio',{});closeOverlay();}
        },
        searchCities:()=>{
            const query=$('cityQuery').value.trim();if(query.length<2){notify('Saisissez au moins deux caractères.');return;}
            empty($('cityResults'),native?'Recherche…':'La recherche de villes nécessite l’application Android.');
            if(native)send('cities',{query,request:++state.cityRequest});
        },
        testWaze:()=>{if(saveSettings()){if(!panelSettings)closeOverlay();setTimeout(()=>openWaze(false),100);}},
        framePreview:()=>{if(saveSettings())send('framePreview');},
        tuyaTest:()=>{if(saveSettings()){empty($('tuyaScenes'),'Vérification de l’accès Tuya…');send('tuyaTest');}},
        clearSecret:()=>{send('saveSettings',{clearSecret:true});},
        weatherRefresh:()=>{if(saveSettings())send('weatherRefresh');}
    };
    for(const type of ['powerSettings','wazeSetup','wazeBack','spectrum','speedWarnings','keyboardSettings','keyboardPicker','systemBars','appInfo','notificationAccess','permissions','notificationPermission','defaultLauncher','androidSettings','wifiSettings','bluetoothSettings','diagnostics','copyDiagnostics','openMusic','openTuya'])actions[type]=()=>send(type);
    document.addEventListener('click',event=>{
        const section=event.target.closest('[data-section]');
        if(section){openSettings(section.dataset.section);return;}
        const button=event.target.closest('[data-act]');
        if(button && actions[button.dataset.act]){event.preventDefault();actions[button.dataset.act]();}
    });
    $('settingsForm').addEventListener('submit',event=>{event.preventDefault();saveSettings();});
    $('radioQuery').addEventListener('keydown',event=>{if(event.key==='Enter'){event.preventDefault();searchRadio();}});
    $('cityQuery').addEventListener('keydown',event=>{if(event.key==='Enter'){event.preventDefault();actions.searchCities();}});
    document.addEventListener('keydown',event=>{if(event.key==='Escape')closeOverlay();});
    window.RoadDeck={
        openWaze, openSettings, radioDirectory, cockpitCommand,
        back:()=>{
            if(state.overlay||panelSettings){closeOverlay();return;}
            const target=panel();
            if(!target||(!target.dismissDrawer()&&!target.dismissModal()))openSettings();
        },
        receive:message=>{
            const data=message.data||{};
            switch(message.type){
                case 'auxiliary':
                    setText('speedToggle',data.speed?'Désactiver l’alerte visuelle':'Activer l’alerte visuelle');
                    setText('keyboardInfo',['Activez RoadDeck AZERTY dans Android, puis sélectionnez-le.','Clavier activé. Choisissez RoadDeck AZERTY.','RoadDeck AZERTY est sélectionné.'][data.keyboard]||'');
                    break;
                case 'appearance':
                    Object.assign(state.settings,data);relay('settings',panelPreferences());break;
                case 'mediaLibrary':relay('mediaLibrary',data);break;
                case 'bootHealth':bootHealth(data);break;
                case 'spectrumState':
                    state.settings.audioSpectrum=!!data.enabled;
                    setText('spectrumToggle',data.enabled?'Désactiver le spectre audio':'Activer le spectre audio');
                    setText('spectrumInfo',data.message);
                    break;
                case 'settings':
                    state.settings={...state.settings,...data};if(window.RoadDeckThemes)window.RoadDeckThemes.restore(state.settings);fillSettings();relay('settings',panelPreferences());
                    state.initialized=true; // Automatic startup belongs to the native activity lifecycle.
                    break;
                case 'saved': $('settingsForm').elements.tuyaSecret.value='';$('saveStatus').textContent=data.message||'Enregistré';notify(data.message);break;
                case 'state':
                    state.music=data.music||{};state.radio=data.radio||{};
                    relay('state',data);break;
                case 'favorites':state.favorites=Array.isArray(data)?data:[];relay('favorites',state.favorites);break;
                case 'weather':state.weather=data;relay('weather',data);break;
                case 'notice':notify(data.message);break;
                case 'error':notify(data.message,true);break;
                case 'gateState':
                    relay('gateState',data);if(!panel()&&!data.busy)notify(data.message,!!data.error);break;
                case 'radioResults':
                    if(data.request!==state.radioRequest||state.overlay!=='radio')break;
                    if(data.error){empty($('pickerResults'),data.error);notify(data.error,true);}else showStations(data.stations||[]);break;
                case 'musicPlayers':relay('musicPlayers',data);break;
                case 'appDrawer':relay('appDrawer',data);break;
                case 'apps':showApps(data);break;
                case 'cities':
                    if(data.request!==state.cityRequest||state.overlay!=='settings')break;
                    replaceContents($('cityResults'));
                    for(const city of data.items||[]) {
                        const name=[city.name,city.admin1,city.country].filter(Boolean).join(', ');
                        $('cityResults').append(resultButton(name,'Choisir',()=>{
                            const values={weatherCity:city.name,weatherLat:String(city.latitude),weatherLon:String(city.longitude)};
                            for(const [k,v] of Object.entries(values))$('settingsForm').elements[k].value=v;
                            saveSettings(values);replaceContents($('cityResults'));send('weatherRefresh');
                        }));
                    }
                    if(!$('cityResults').children.length)empty($('cityResults'),'Aucune ville trouvée.');break;
                case 'tuyaScenes':
                    replaceContents($('tuyaScenes'));
                    for(const scene of Array.isArray(data)?data:[])$('tuyaScenes').append(resultButton(scene.name,scene.id,()=>{
                        $('settingsForm').elements.tuyaScene.value=scene.id;notify('Scène sélectionnée. Enregistrez les réglages pour la conserver.');
                    }));
                    if(!$('tuyaScenes').children.length)empty($('tuyaScenes'),'Connexion réussie, aucune scène disponible dans ce Home ID.');
                    else notify('Connexion Tuya réussie. Aucune commande de portail n’a été envoyée.');break;
                case 'wazeState': state.waze=data||{};renderWaze();break;
                case 'diagnostics':
                    const panel=data.wazePanel||{};
                    const accessibilityGranted=typeof data.accessibilityGranted==='boolean'?data.accessibilityGranted:panel.accessibilityGranted;
                    const accessibilityConnected=typeof data.accessibilityConnected==='boolean'?data.accessibilityConnected:panel.serviceConnected;
                    const diagnosticLines=[
                        `${data.device||''} — Android ${data.android||'?'} (API ${data.sdk||'?'})`,
                        `Écran : ${data.width||'?'} × ${data.height||'?'}`,
                        `Waze installé : ${data.wazeInstalled?'oui':'non'}`,
                        `Mode : ${panel.mode==='split'?'écran partagé':panel.mode||'écran partagé'}`,
                        `Autorisation d’accessibilité accordée : ${accessibilityGranted===true?'oui':accessibilityGranted===false?'non':'non déterminée'}`,
                        `Service d’accessibilité connecté : ${accessibilityConnected===true?'oui':accessibilityConnected===false?'non':'non déterminé'}`,
                        `Commande d’écran partagé : ${panel.splitActionAvailability==='available'?'disponible':panel.splitActionAvailability==='unavailable'?'absente':'non déterminée'}`,
                        `Panneau actif : ${panel.active?'oui':'non'}`,
                        `Demande en cours : ${panel.requested?'oui':'non'}`,
                        `État : ${panel.message||'aucune demande en cours'}`,
                        `Habillage : ${typeof panel.frameStatus==='string'&&panel.frameStatus.trim()?panel.frameStatus:'état non déterminé'}`,
                        `Habillage visible : ${panel.frameVisible===true?'oui':panel.frameVisible===false?'non':'non déterminé'}`,
                        'Position et largeur : gérées par Android',
                        `Accès aux sessions musicales : ${data.musicAccess?'autorisé':'non autorisé'}`,
                        `Service musical connecté : ${data.musicListenerConnected?'oui':'non'}`,
                        `Tuya / Smart Life installé : ${data.tuyaInstalled?'oui':'non'}`,
                        `Internet : ${data.online?'disponible':'non vérifié'}`
                    ];
                    if(typeof data.exitSummary==='string'&&data.exitSummary.trim())diagnosticLines.push('',data.exitSummary);
                    if(typeof data.diagnosticReport==='string'&&data.diagnosticReport.trim())diagnosticLines.push('','Rapport local :',data.diagnosticReport);
                    $('diagnostics').textContent=diagnosticLines.join('\n');break;
            }
        }
    };
    if(window.RoadDeckThemes)window.RoadDeckThemes.editor(data=>{
        Object.assign(state.settings,data);
        relay('settings',panelPreferences());
        if(native)send('appearance',data);
    });
    addEventListener('resize',layout);layout();fillSettings();
    if(panelSettings)openSettings('general');
    else {
        $('cockpit').hidden=false;
        $('cockpitPanel').setAttribute('src','overlay.html?cockpit=1');
    }
    if(native)send('ready');
})();
