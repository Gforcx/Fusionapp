'use strict';
(()=>{
    const keys=['accent','accent2','base','surface','ink','muted','onAccent'];
    const names=['Accent','Dégradé','Fond','Cartes','Texte','Détails','Boutons'];
    const presets=[
        ['amethyste','Améthyste','CBA6FF 9C83F8 0C0D1D 222139 F9F7FF D4CDEB 1C1036'],
        ['ocean','Océan','68EEFF 5BA9FF 06141F 102C40 F1FBFF BCDFEE 031B2A'],
        ['ambre','Ambre','FFD782 F49D41 131417 2B2927 FFF9ED E6D7C2 28190B'],
        ['rubis','Rubis','FF9AAB F56778 190F18 362030 FFF5F8 F3CBD6 300913'],
        ['foret','Forêt','83F1BE 49CCAA 071916 14362D F2FFF9 BCE3D3 04291F'],
        ['glacier','Glacier','1566B8 294799 E8F0F7 F8FBFF 122338 415B76 FFFFFF']
    ].map(row=>{
        const palette={};row[2].split(' ').forEach((value,i)=>palette[keys[i]]='#'+value);
        return {id:row[0],name:row[1],palette};
    });
    const $=id=>document.getElementById(id);
    const valid=p=>p&&keys.every(k=>/^#[0-9a-f]{6}$/i.test(p[k]));
    function light(hex){
        const c=[1,3,5].map(i=>parseInt(hex.slice(i,i+2),16)/255).map(v=>v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4));
        return .2126*c[0]+.7152*c[1]+.0722*c[2];
    }
    function contrast(a,b){const x=light(a)+.05,y=light(b)+.05;return Math.max(x/y,y/x);}
    let active=presets[0],custom=[],motion=1,editing=null,slot=0,send=null;
    function colors(target,p){
        keys.forEach(k=>target.style.setProperty('--'+(k==='onAccent'?'on-accent':k),p[k]));
    }
    function apply(d){
        const el=document.documentElement;
        const predefined=presets.find(p=>p.id===d.theme);
        const palette=valid(d.palette)?d.palette:(predefined||presets[0]).palette;
        el.dataset.theme=predefined?predefined.id:valid(d.palette)?'custom':'amethyste';
        el.dataset.light=String(light(palette.base)>.35);
        el.dataset.motion=String([0,1,2].includes(d.motion)?d.motion:1);
        colors(el,palette);
    }
    function button(container,text,click){
        const b=document.createElement('button');b.type='button';b.textContent=text;
        b.addEventListener('click',click);container.appendChild(b);return b;
    }
    function clear(el){while(el.firstChild)el.removeChild(el.firstChild);}
    function redraw(){
        const list=$('palettes');clear(list);
        for(const p of presets.concat(custom)){
            const b=button(list,'',()=>choose(p)),swatch=document.createElement('span'),name=document.createElement('strong');
            b.id='pick-'+p.id;b.setAttribute('aria-pressed',String(active.id===p.id));
            colors(swatch,p.palette);name.textContent=p.name;b.append(swatch,name);
        }
        $('editTheme').hidden=!active.id.startsWith('user');
        for(let i=0;i<3;i++)$('motion'+i).setAttribute('aria-pressed',String(i===motion));
    }
    function cancel(){
        if(!editing)return false;
        $('themeEditor').hidden=true;editing=null;$('deleteTheme').textContent='Supprimer';return true;
    }
    function choose(p){
        cancel();active=p;
        const data={theme:p.id,palette:p.palette,motion,themes:custom};
        apply(data);redraw();send(data);
    }
    function refresh(){
        const p=editing.palette,bar=$('themeSlots');
        for(let i=0;i<keys.length;i++){
            const item=bar.children[i];item.setAttribute('aria-pressed',String(i===slot));
            item.style.setProperty('--dot',p[keys[i]]);
        }
        colors($('paintPreview'),p);
        $('hexColor').value=p[keys[slot]];
        const ok=Math.min(contrast(p.base,p.ink),contrast(p.surface,p.ink),contrast(p.base,p.muted),contrast(p.surface,p.muted),
            contrast(p.accent,p.onAccent),contrast(p.accent2,p.onAccent))>=3;
        $('themeHelp').textContent=ok?'':'Contraste insuffisant. Modifiez le texte, les boutons ou leur fond.';
        $('saveTheme').disabled=!ok;
    }
    function edit(isNew){
        if(isNew&&custom.length>=16){$('themeReport').textContent='16 thèmes personnels enregistrés. Modifiez ou supprimez un thème.';return;}
        editing={id:isNew?'user'+Date.now():active.id,name:isNew?'Mon thème '+(custom.length+1):active.name,palette:{...active.palette}};
        $('deleteTheme').hidden=isNew;$('deleteTheme').textContent='Supprimer';$('themeName').value=editing.name;
        $('themeEditor').hidden=false;slot=0;refresh();
        $('themeEditor').scrollIntoView({block:'start'});
    }
    function editor(save){
        send=save;
        $('newTheme').addEventListener('click',()=>edit(true));
        $('editTheme').addEventListener('click',()=>edit(false));
        $('cancelTheme').addEventListener('click',cancel);
        $('saveTheme').addEventListener('click',()=>{
            if(!editing||$('saveTheme').disabled)return;
            editing.name=$('themeName').value.trim().slice(0,32)||editing.name;
            custom=custom.filter(p=>p.id!==editing.id).concat([editing]);
            choose(editing);$('themeReport').textContent='';
        });
        $('deleteTheme').addEventListener('click',()=>{
            if($('deleteTheme').textContent!=='Confirmer la suppression'){$('deleteTheme').textContent='Confirmer la suppression';return;}
            custom=custom.filter(p=>p.id!==editing.id);choose(presets[0]);$('themeReport').textContent='';
        });
        for(let i=0;i<3;i++)$('motion'+i).addEventListener('click',()=>{motion=i;choose(active);});
        names.forEach((name,i)=>button($('themeSlots'),name,()=>{slot=i;refresh();}));
        for(const color of 'FFFFFF E9EAF8 C8CFE5 9FAECB 6D7288 333D55 1C2232 090E19 000000 322043 491F2C 43352A 183635 163447 6246C0 123E82 107869 A62048 F782AB FF6059 FFA03A FAE18B A3E770 58F5C4 70E2FF 79ABFF CBA6FF'.split(' ')){
            const tile=button($('colorTray'),'',()=>{editing.palette[keys[slot]]='#'+color;refresh();});
            tile.style.setProperty('--dot','#'+color);tile.setAttribute('aria-label','#'+color);
        }
        $('hexColor').addEventListener('input',()=>{
            const hex=$('hexColor').value.trim().replace(/^#/,'');
            if(/^[a-f0-9]{6}$/i.test(hex)){editing.palette[keys[slot]]='#'+hex;refresh();}
            else{$('themeHelp').textContent='Utilisez six chiffres ou lettres de A à F.';$('saveTheme').disabled=true;}
        });
        redraw();
    }
    function restore(data){
        custom=Array.isArray(data.themes)?data.themes.filter(p=>p&&valid(p.palette)&&/^user[0-9]+$/.test(p.id)):[];
        active=presets.concat(custom).find(p=>p.id===data.theme)||presets[0];
        motion=[0,1,2].includes(data.motion)?data.motion:1;
        apply(data);if(send)redraw();
    }
    window.RoadDeckThemes={apply,restore,editor,cancel};
})();
