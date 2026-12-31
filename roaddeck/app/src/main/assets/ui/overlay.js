'use strict';
(() => {
    const $=id=>document.getElementById(id);
    function setText(id,value){const node=$(id),text=String(value);if(node.textContent!==text)node.textContent=text;}
    function replaceContents(parent,child){
        while(parent.firstChild)parent.removeChild(parent.firstChild);
        if(child)parent.appendChild(child);
    }
    const state={expanded:'music',hiddenApps:new Set(),editing:false,tab:'music',touched:false,music:{},radio:{},favorites:[],settings:{musicName:'Spotify',radioBuffer:15,splitFrame:true},weather:{},gateToken:'',timer:0,confirmTimer:0};
    const cockpit=/(?:^|[?&])cockpit=1(?:&|$)/.test(window.location?window.location.search:'');
    const send=(type,data={})=>{
        if(cockpit){
            const host=window.parent&&window.parent!==window&&window.parent.RoadDeck;
            if(host&&host.cockpitCommand)host.cockpitCommand(type,data);
            return;
        }
        if(window.Native&&typeof window.Native.post==='function')window.Native.post(JSON.stringify({type,data}));
    };
    if(cockpit){
        $('closeButton').hidden=true;
        $('panelAssistant').hidden=false;setText('panelAssistant','Réglages Waze');
        $('systemBarsButton').setAttribute('aria-label','Réglages Android');
    }
    function toast(text,error=false){clearTimeout(state.timer);$('message').textContent=String(text||'');$('message').classList.toggle('error',error);$('message').hidden=false;state.timer=setTimeout(()=>$('message').hidden=true,6500);}
    function clock(){const now=new Date();setText('clock',now.toLocaleTimeString('fr-FR',{hour:'2-digit',minute:'2-digit'}));setText('date',now.toLocaleDateString('fr-FR',{weekday:'short',day:'numeric',month:'short'}));}
    function duration(ms){const s=Math.floor(Math.max(0,Number(ms)||0)/1000);return `${Math.floor(s/60)}:${String(s%60).padStart(2,'0')}`;}
    function tab(value,user=true){state.tab=value;if(user)state.touched=true;render();}
    function switchSource(next){
        if(state.tab===next){if(next==='music')players();return;}
        const radio=state.radio||{},music=state.music||{};
        tab(next);
        if(next==='radio'&&radio.url&&music.playing&&!radio.wanted)
            send('radioControl',{action:'play'});
        if(next==='music'&&(radio.wanted||radio.playing))
            send('media',{action:'play'});
    }
    function render(){
        const radio=state.tab==='radio',m=radio?state.radio:state.music;
        $('musicTab').setAttribute('aria-selected',String(!radio));$('radioTab').setAttribute('aria-selected',String(radio));
        const warm=!!state.radio.preloaded&&!state.radio.wanted;
        $('radioTab').classList.toggle('radio-ready',warm);
        $('radioTab').setAttribute('aria-label',warm?'Radio prête':state.radio.preloading?'Radio en préparation':'Radio');
        $('sources').hidden=!radio;$('libraryButton').hidden=radio;
        $('source').setAttribute('aria-label',radio?'Choisir une station':'Ouvrir le lecteur musical');
        $('timeline').disabled=radio||!m.seekable||!m.duration;
        const favorite=radio&&m.url&&state.favorites.some(f=>f.url===m.url);
        $('favoriteButton').hidden=!radio||!m.url;
        $('favoriteButton').setAttribute('aria-label',favorite?'Retirer la radio des favoris':'Ajouter la radio aux favoris');
        setText('favoriteButton',favorite?'♥':'♡');
        const hasArt=(radio?!!m.url:m.active===true)&&typeof m.art==='string'&&/^data:image\/(jpeg|png|webp);base64,/.test(m.art);
        const cover=hasArt?m.art:'cover.webp';
        $('radioArt').hidden=!radio||hasArt;
        $('cover').alt=radio?'Visuel de la radio':'Pochette';
        // Never keep a previous track's image across a radio/app change.
        for(const target of [$('cover'),$('albumBackdrop'),$('summaryCover')]){
            if(target.getAttribute('src')!==cover)target.setAttribute('src',cover);
        }
        $('mediaCard').classList.toggle('has-art',hasArt);
        $('mediaCard').classList.toggle('radio-mode',radio);
        $('mediaCard').classList.toggle('playing',(radio?hasArt:!!m.active)&&m.playing===true);
        const active=$('mediaCard').classList.contains('playing')&&hasArt;
        if(!active||state.motionCover!==cover){resetPulse();state.motionCover=cover;}
        $('trackTitle').textContent=radio?m.name||'Choisir une radio':m.active?m.title||'Votre musique':`Ouvrir ${m.app||state.settings.musicName||'le lecteur'}`;
        $('trackArtist').textContent=radio?m.track||m.status||'Radio Internet':m.active?m.artist||m.app||'':m.authorized===false?'Autoriser les commandes dans Réglages':'Votre application musicale';
        const resume=!radio&&!m.playing&&typeof m.resumeStatus==='string'?m.resumeStatus.trim():'';
        setText('resumeStatus',resume);
        $('resumeStatus').hidden=!resume;
        $('trackArtist').hidden=!!resume&&!m.active;
        $('mediaCard').classList.toggle('has-resume',!!resume);
        setText('summaryTitle',$('trackTitle').textContent);
        setText('summaryArtist',$('trackArtist').textContent);
        $('summaryCover').hidden=radio&&!hasArt;$('summaryRadio').hidden=!radio||hasArt;
        const playing=radio?m.wanted||m.playing:m.playing;
        $('playButton').querySelector('use').setAttribute('href',playing?'#pause':'#play');$('playButton').setAttribute('aria-label',playing?'Pause':'Lecture');
        const buffer=Math.max(0,Number(m.buffered)||0),total=Number(m.initialBuffer)||state.settings.radioBuffer;
        const fraction=radio?buffer/total:m.duration>0?(m.position||0)/m.duration:0;
        $('progress').style.width=`${Math.max(0,Math.min(1,fraction||0))*100}%`;
        $('mediaStatus').textContent=radio?m.url?(m.preloaded?'Prête · '+buffer+' s':m.loading||m.preloading?`Tampon ${buffer} / ${total} s`:`Réserve ${buffer} s`):'Internet':m.duration>0?`${duration(m.position)} / ${duration(m.duration)}`:m.app||state.settings.musicName||'Musique';
    }
    for(const target of [$('cover'),$('albumBackdrop'),$('summaryCover')])target.addEventListener('error',()=>{
        if(target.getAttribute('src')==='cover.webp')return;
        target.setAttribute('src','cover.webp');
        $('mediaCard').classList.toggle('has-art',false);
        if(state.tab==='radio'){
            $('radioArt').hidden=false;$('summaryRadio').hidden=false;$('summaryCover').hidden=true;
        }
    });
    function condition(w){
        const code=w.code;
        if(!Number.isInteger(code)||code<0)return '';
        if(code===0)return w.day===false?'Nuit claire':'Ciel dégagé';
        if(code===1)return 'Peu nuageux';
        if(code===2)return 'Éclaircies';
        if(code===3)return 'Couvert';
        if(code===45||code===48)return 'Brouillard';
        if(code>=51&&code<=55)return 'Bruine';
        if(code===56||code===57)return 'Bruine verglaçante';
        if(code>=61&&code<=65)return 'Pluie';
        if(code===66||code===67)return 'Pluie verglaçante';
        if(code>=71&&code<=77)return 'Neige';
        if(code>=80&&code<=82)return 'Averses';
        if(code===85||code===86)return 'Averses de neige';
        if(code===95||code===97)return 'Orage';
        if(code===96||code===99)return 'Orage de grêle';
        return '';
    }
    function weather(){
        const w=state.weather,valid=Number.isFinite(w.temperature);
        const stamp=valid&&Number.isFinite(w.updatedAt)?new Date(w.updatedAt).toLocaleTimeString('fr-FR',{hour:'2-digit',minute:'2-digit'}):'';
        const stale=valid&&(Date.now()-w.updatedAt>1800000||w.error);
        setText('temperature',valid?Math.round(w.temperature)+' °C':'-- °C');
        setText('weatherText',w.city||state.settings.weatherCity||'Choisir une ville');
        setText('conditions',valid?condition(w):w.error?'Météo indisponible':state.settings.weatherCity?'En attente de la météo':'Sélectionnez une ville');
        setText('range',valid&&Number.isFinite(w.low)&&Number.isFinite(w.high)?'Min. '+Math.round(w.low)+'°   ·   Max. '+Math.round(w.high)+'°':'');
        setText('weatherStamp',(stale?'Ancienne donnée · ':'')+(stamp?stamp+' · ':'')+'Open-Meteo');
        $('weatherCard').classList.toggle('stale',!!stale);
        if(window.RoadDeckWeather)window.RoadDeckWeather.update(w);
    }
    // A folded card has only its summary button. Expanding one is a layout
    // change, never a request to start a player or actuate the gate.
    function showCard(name){
        state.expanded=name;
        $('panel').dataset.expanded=name;
        for(const id of ['music','weather','gate']){
            $(id+'Summary').setAttribute('aria-expanded',String(name===id));
            $(id+'Details').setAttribute('aria-hidden',String(name!==id));
        }
        $('appsButton').setAttribute('aria-expanded',String(name==='apps'));
        $('appDrawer').hidden=name!=='apps';
    }
    function expand(name){
        if(state.expanded==='apps')dismissDrawer();
        showCard(state.expanded===name?'music':name);
    }
    function cancelConfirm(notify=true){clearTimeout(state.confirmTimer);state.gateToken='';$('confirm').hidden=true;if(notify)send('gateCancel');}
    function stations(){
        send('favorites');const list=$('stationList');replaceContents(list);
        for(const item of state.favorites){const b=document.createElement('button');b.textContent=item.name||'Radio';b.addEventListener('click',()=>{send('radioPlay',item);$('stations').hidden=true;tab('radio');});list.append(b);}
        if(!list.children.length){const p=document.createElement('p');p.textContent='Ajoutez vos radios favorites dans les réglages.';list.append(p);}
        $('stations').hidden=false;
    }
    // Keep only the currently open batch. A delayed response from an earlier
    // opening must never repopulate the drawer or launch an app.
    let drawerRequest=0,drawerDone=false;
    const drawerTiles=[];
    function dismissDrawer(){
        if($('appDrawer').hidden)return false;
        $('appSearch').blur();drawerRequest++;drawerTiles.length=0;replaceContents($('appGrid'));
        showCard('music');
        return true;
    }
    function openDrawer(){
        showCard('apps');
        drawerDone=false;drawerTiles.length=0;$('appSearch').value='';replaceContents($('appGrid'));
        editApps(false);
        $('appGrid').scrollTop=0;setText('drawerStatus','Chargement des applications…');
        send('appDrawer',{request:++drawerRequest});
    }
    function normalized(text){
        return String(text||'').toLocaleLowerCase('fr-FR').normalize('NFD').replace(/[\u0300-\u036f]/g,'');
    }
    function restoreHidden(items){
        if(!Array.isArray(items))return;
        state.hiddenApps=new Set(items.filter(id=>typeof id==='string'&&id));
        if(state.expanded==='apps')filterApps();
    }
    function editApps(editing){
        state.editing=editing;
        $('editApps').setAttribute('aria-pressed',String(editing));
        $('appDrawer').classList.toggle('editing',editing);
        $('editHint').hidden=!editing;
        setText('editApps',editing?'Terminé':'Masquer');
        filterApps();
    }
    function filterApps(){
        const search=normalized($('appSearch').value.trim());let count=0;
        for(const entry of drawerTiles){
            const hidden=state.hiddenApps.has(entry.id),button=entry.button;
            // Keep every matching tile in place in edit mode, including hidden
            // ones. The same component can be restored with a second tap.
            button.hidden=(!state.editing&&hidden)||(!!search&&!entry.key.includes(search));
            button.classList.toggle('is-hidden',hidden);
            button.setAttribute('aria-label',state.editing?(hidden?'Réafficher ':'Masquer ')+entry.name:entry.name);
            if(!button.hidden)count++;
        }
        const empty=search?'Aucune application trouvée.':drawerTiles.length?'Toutes les applications sont masquées. Touchez « Masquer » pour les réafficher.':'Aucune application disponible.';
        setText('drawerStatus',drawerDone?(count?'':empty):'Chargement des applications…');
    }
    $('editApps').addEventListener('click',()=>editApps(!state.editing));
    function appendApps(data){
        if($('appDrawer').hidden||data.request!==drawerRequest||drawerDone)return;
        if(data.reset){drawerTiles.length=0;replaceContents($('appGrid'));}
        for(const item of Array.isArray(data.items)?data.items:[]){
            if(!item||typeof item.package!=='string'||!item.package)continue;
            const name=String(item.name||item.package),button=document.createElement('button');
            button.className='app-tile';button.type='button';button.dataset.package=item.package;
            button.setAttribute('aria-label',name);
            const launch={package:item.package};
            if(typeof item.component==='string'&&item.component)launch.component=item.component;
            if(typeof item.icon==='string'&&/^data:image\/png;base64,/.test(item.icon)){
                const icon=document.createElement('img');icon.alt='';icon.src=item.icon;button.appendChild(icon);
            }else{
                const fallback=document.createElement('strong');fallback.textContent=name.slice(0,1).toUpperCase();button.appendChild(fallback);
            }
            const label=document.createElement('span');label.textContent=name;button.appendChild(label);
            const id=launch.component||launch.package,batch=drawerRequest;
            button.dataset.component=id;
            button.addEventListener('click',()=>{
                if(state.expanded!=='apps'||batch!==drawerRequest||button.hidden)return;
                if(state.editing){
                    if(state.hiddenApps.has(id))state.hiddenApps.delete(id);
                    else state.hiddenApps.add(id);
                    filterApps();
                    send('setHiddenApps',{items:Array.from(state.hiddenApps)});
                    return;
                }
                if(!state.hiddenApps.has(id)&&dismissDrawer())send('openApp',launch);
            });
            $('appGrid').appendChild(button);drawerTiles.push({button,id,name,key:normalized(name+' '+item.package)});
        }
        drawerDone=!!data.done;filterApps();
        if(data.error)setText('drawerStatus',String(data.error));
    }
    $('closeDrawer').addEventListener('click',dismissDrawer);
    $('appSearch').addEventListener('input',()=>{filterApps();$('appGrid').scrollTop=0;});
    let playerRequest=0,allPlayers=false,playerDone=false;
    const playerPackages=new Set();
    function closePlayers(){
        if($('players').hidden)return false;
        playerRequest++;$('players').hidden=true;playerPackages.clear();replaceContents($('playerList'));
        return true;
    }
    function players(all=false){
        allPlayers=all;playerDone=false;playerPackages.clear();
        $('players').hidden=false;replaceContents($('playerList'));$('playerList').scrollTop=0;
        setText('playerHeading',all?'Autres applications':'Lecteurs de musique');
        setText('otherPlayers',all?'Lecteurs détectés':'Autres applications');
        setText('playerHint','Recherche sur cet appareil…');
        send('musicPlayers',{request:++playerRequest,all});
    }
    function appendPlayers(data){
        if($('players').hidden||data.request!==playerRequest||playerDone)return;
        if(data.reset){playerPackages.clear();replaceContents($('playerList'));}
        const selected=data.selected||state.music.package||state.settings.musicPackage;
        for(const item of Array.isArray(data.items)?data.items:[]){
            const pkg=item&&item.package;
            if(typeof pkg!=='string'||!pkg||pkg==='com.waze'||playerPackages.has(pkg))continue;
            playerPackages.add(pkg);
            const el=document.createElement('button'),label=document.createElement('span'),req=playerRequest;
            el.type='button';el.dataset.package=pkg;
            el.setAttribute('aria-pressed',String(pkg===selected));
            label.textContent=String(item.name||pkg);
            if(typeof item.icon==='string'&&/^data:image\/png;base64,/.test(item.icon)){
                const icon=document.createElement('img');icon.alt='';icon.src=item.icon;el.appendChild(icon);
            }else{
                const fallback=document.createElement('strong');fallback.textContent=label.textContent.slice(0,1);el.appendChild(fallback);
            }
            el.appendChild(label);
            if(pkg===selected){const tick=document.createElement('b');tick.textContent='✓';el.appendChild(tick);}
            el.addEventListener('click',()=>{
                if(req!==playerRequest||!closePlayers())return;
                state.touched=true;send('selectPlayer',{package:pkg});
            });
            $('playerList').appendChild(el);
        }
        playerDone=!!data.done;
        setText('playerHint',data.error||(playerPackages.size?'':playerDone?'Aucun lecteur détecté. Essayez les autres applications.':'Recherche sur cet appareil…'));
    }
    $('closePlayers').addEventListener('click',closePlayers);
    $('otherPlayers').addEventListener('click',()=>players(!allPlayers));
    document.addEventListener('keydown',e=>{if(e.key==='Escape'&&!closePlayers())dismissDrawer();});
    let musicRequest=0,folders=[],catalogApp='',speedTimer=0,polarity=1;
    const animations=[];
    function resetPulse(){
        for(const animation of animations)animation.cancel();
        animations.length=0;
    }
    function pulse(level){
        const mode=state.settings.motion===undefined?1:state.settings.motion;
        if(!mode||!Number.isFinite(level)||level<=0||!$('mediaCard').classList.contains('playing')
            ||!$('mediaCard').classList.contains('has-art')||!$('cover').animate||
            (window.matchMedia&&window.matchMedia('(prefers-reduced-motion: reduce)').matches))return;
        const node=state.expanded==='music'?$('cover'):$('summaryCover');
        const intensity=Math.min(1,level)*(mode===2?1:.53);
        polarity*=-1;
        const x=polarity*2.15*intensity;
        // Only the artwork moves. The button and its hit target remain stationary.
        const first=window.getComputedStyle?window.getComputedStyle(node).transform:'none';
        resetPulse();
        animations.push(node.animate([{transform:first,offset:0},
            {transform:'translate3d('+x+'px,'+(-1.6*intensity)+'px,0) scale('+(1+.077*intensity)+') rotate('+(x*.47)+'deg)',offset:.18},
            {transform:'translate3d('+(-x*.4)+'px,0,0) scale('+(1+.033*intensity)+')',offset:.47},
            {transform:'none',offset:1}],{duration:380,easing:'ease-out'}));
    }
    function speed(data){
        clearTimeout(speedTimer);
        const limit=Number(data.limit),known=Number.isFinite(limit)&&limit>0&&limit<=250;
        const over=known&&data.over===true&&Number.isFinite(data.speed)&&data.speed>limit;
        document.body.classList.toggle('overspeed',over);
        $('roadInfo').hidden=!known;
        if(known)speedTimer=setTimeout(()=>speed({}),5500);
    }
    function catalogRequest(cmd){
        setText('catalogStatus',cmd.action==='play'?'Demande de lecture…':'Chargement…');
        if(cmd.action!=='play'&&cmd.action!=='open')replaceContents($('catalogItems'));
        send('mediaLibrary',Object.assign({},cmd,{request:++musicRequest}));
    }
    function currentFolder(){
        const entry=folders[folders.length-1];
        setText('collectionHeading',entry.name);
        $('folderBack').hidden=folders.length<2;
        $('catalogQuery').value=entry.query||'';
        catalogRequest(entry);
    }
    function closeCollection(){
        if($('collection').hidden)return false;
        $('catalogQuery').blur();$('catalogQuery').value='';$('collection').hidden=true;
        folders=[];musicRequest++;replaceContents($('catalogItems'));send('mediaLibrary',{action:'cancel'});
        return true;
    }
    function previousFolder(){
        if($('collection').hidden)return false;
        if(folders.length<=1)return closeCollection();
        folders.pop();currentFolder();return true;
    }
    function openCollection(){
        catalogApp=state.music.app||state.settings.musicName||'le lecteur';
        $('collection').hidden=false;
        setText('catalogOpen','Ouvrir '+catalogApp);
        folders=[{action:'root',name:'Bibliothèque · '+catalogApp}];currentFolder();
    }
    function searchCatalog(){
        const term=$('catalogQuery').value.trim();$('catalogQuery').blur();
        folders=folders.slice(0,1);
        if(term)folders.push({action:'search',name:'Résultats',query:term});
        currentFolder();
    }
    function catalogResult(d){
        if($('collection').hidden||d.request!==musicRequest)return;
        if(d.playRequested||d.opened){closeCollection();return;}
        if(d.app)catalogApp=String(d.app);
        const items=Array.isArray(d.items)?d.items:[];
        const list=$('catalogItems');replaceContents(list);list.scrollTop=0;
        setText('catalogStatus',d.message||(items.length?'':'Aucun élément partagé par ce lecteur.'));
        setText('catalogOpen',($('catalogQuery').value.trim()?'Rechercher dans ':'Ouvrir ')+catalogApp);
        for(const item of items){
            const name=String(item.name||'Sans titre'),r=musicRequest;
            const button=document.createElement('button'),text=document.createElement('span'),sub=document.createElement('small'),mark=document.createElement('b');
            button.type='button';text.textContent=name;sub.textContent=item.subtitle||'';
            text.appendChild(sub);mark.textContent=item.browsable?'›':'▶';button.append(text,mark);
            button.addEventListener('click',()=>{
                if($('collection').hidden||r!==musicRequest)return;
                if(item.browsable){folders.push({name,action:'children',id:item.id});currentFolder();}
                else if(item.playable)catalogRequest({action:'play',id:item.id});
            });
            list.appendChild(button);
        }
    }
    $('folderBack').addEventListener('click',previousFolder);
    $('closeCollection').addEventListener('click',closeCollection);
    $('catalogSubmit').addEventListener('click',searchCatalog);
    $('catalogQuery').addEventListener('keydown',e=>{if(e.key==='Enter'){e.preventDefault();searchCatalog();}});
    $('catalogQuery').addEventListener('input',()=>setText('catalogOpen',($('catalogQuery').value.trim()?'Rechercher dans ':'Ouvrir ')+catalogApp));
    $('catalogOpen').addEventListener('click',()=>{$('catalogQuery').blur();catalogRequest({action:'open',query:$('catalogQuery').value.trim()});});
    const actions={
        library:openCollection,
        expandWeather:()=>expand('weather'),expandMusic:()=>expand('music'),expandGate:()=>expand('gate'),
        drawer:openDrawer,music:()=>switchSource('music'),radio:()=>switchSource('radio'),
        source:()=>state.tab==='radio'?stations():send('openMusic'),
        previous:()=>send(state.tab==='radio'?'radioStep':'media',state.tab==='radio'?{direction:-1}:{action:'previous'}),
        next:()=>send(state.tab==='radio'?'radioStep':'media',state.tab==='radio'?{direction:1}:{action:'next'}),
        play:()=>send(state.tab==='radio'?'radioControl':'media',{action:'toggle'}),
        gate:()=>{if(state.expanded==='gate'&&!$('gateButton').disabled)send('gate');},
        gateSettings:()=>send('settings',{page:'gate'}),weather:()=>send('settings',{page:'weather'}),
        settings:()=>send('settings',{page:cockpit?'general':'waze'}),
        assistant:()=>state.needsSetup?send('wazeSetup'):send('settings',{page:'waze'}),
        favorite:()=>{
            const r=state.radio;
            if(state.tab==='radio'&&r.url)send('favorite',{url:r.url,name:r.name,uuid:r.uuid,hls:r.hls,favicon:r.favicon});
        },
        systemBars:()=>send(cockpit?'androidSettings':'systemBars'),stop:()=>send('stop')
    };
    document.addEventListener('click',e=>{const b=e.target.closest('[data-act]');if(b&&actions[b.dataset.act]){e.preventDefault();actions[b.dataset.act]();}});
    $('timeline').addEventListener('click',event=>{
        const music=state.music;
        if(state.expanded!=='music'||state.tab==='radio'||!music.seekable||!music.duration)return;
        const box=$('timeline').getBoundingClientRect();
        const fraction=Math.max(0,Math.min(1,(event.clientX-box.left)/box.width));
        send('media',{action:'seek',position:Math.round(fraction*music.duration)});
    });
    $('cancelGate').addEventListener('click',()=>cancelConfirm());
    $('confirmGate').addEventListener('click',()=>{const token=state.gateToken;cancelConfirm(false);if(token)send('gateConfirm',{token});});
    $('closeStations').addEventListener('click',()=>$('stations').hidden=true);
    $('searchRadio').addEventListener('click',()=>{$('stations').hidden=true;send('settings',{page:'radioDirectory'});});
    window.RoadDeckOverlay={dismissDrawer,openDrawer,dismissModal:()=>{
        if(closePlayers()||previousFolder())return true;
        if(!$('stations').hidden){$('stations').hidden=true;return true;}
        if(!$('confirm').hidden){cancelConfirm();return true;}
        return false;
    },receive:message=>{
        const d=message.data||{};
        switch(message.type){
            case 'beat':pulse(d.level);break;
            case 'speed':speed(d);break;
            case 'mediaLibrary':catalogResult(d);break;
            case 'settings':Object.assign(state.settings,d);
                if(window.RoadDeckThemes)window.RoadDeckThemes.apply(state.settings);
                if(state.settings.motion===0)resetPulse();restoreHidden(d.hiddenApps);document.body.classList.toggle('unified-frame',state.settings.splitFrame!==false);render();weather();break;
            case 'musicPlayers':appendPlayers(d);break;
            case 'appDrawer':appendApps(d);break;
            case 'showRadio':tab('radio');break;
            case 'wazeState':
                if(cockpit){
                    state.needsSetup=d.serviceConnected===false&&!d.requested&&!d.manualPanel;
                    setText('panelAssistant',state.needsSetup?(d.accessibilityGranted?'Vérifier l’assistant':'Activer l’assistant'):'Réglages Waze');
                }
                const frameText=typeof d.frameStatus==='string'?d.frameStatus.trim():'';
                const emptyCurrentFrame=d.frameGeometryAuthoritative===true&&typeof d.frameDrawnRevision==='number'
                    &&d.frameDrawnRevision>=0&&d.frameDrawnRevision===d.frameRevision&&d.frameNavigationPaintedPixels===0;
                const blockedFrame=d.decorationObstructed===true||d.framePlacementFallback===true||emptyCurrentFrame;
                $('panelFrameNotice').hidden=!(d.active===true&&d.frameEnabled===true&&d.frameVisible===false&&blockedFrame&&frameText);
                setText('panelFrameStatus',frameText);$('panelFrameStatus').setAttribute('title',frameText);break;
            case 'state':if(d.config)restoreHidden(d.config.hiddenApps);state.music=d.music||{};state.radio=d.radio||{};if(state.radio.wanted&&!state.touched)state.tab='radio';render();break;
            case 'favorites':state.favorites=Array.isArray(d)?d:[];render();break;
            case 'weather':state.weather=d;weather();break;
            case 'notice':toast(d.message);break;
            case 'error':
                if(!$('appDrawer').hidden&&!drawerDone){drawerDone=true;setText('drawerStatus',d.message||'Applications indisponibles.');}
                toast(d.message,true);break;
            case 'gateConfirm':cancelConfirm(false);state.gateToken=d.token||'';$('confirm').hidden=false;state.confirmTimer=setTimeout(()=>cancelConfirm(),15000);break;
            case 'cancelConfirm':cancelConfirm(false);break;
            case 'gateState':$('gateButton').disabled=!!d.busy;$('gateButton').textContent=d.busy?'Envoi…':'Ouvrir le portail';if(!d.busy)toast(d.message,!!d.error);break;
        }
    }};
    showCard('music');clock();setInterval(clock,1000);setInterval(weather,60000);render();weather();send('ready');
})();
