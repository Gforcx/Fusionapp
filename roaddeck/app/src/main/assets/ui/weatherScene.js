'use strict';
(() => {
    // All art is local. Weather values only select one of these fixed scenes.
    const kinds = {
        0:'clear',1:'fair',2:'partly',3:'cloudy',45:'fog',48:'fog',
        51:'drizzle',53:'drizzle',55:'drizzle',56:'drizzle',57:'drizzle',
        61:'rain',63:'rain',65:'rain',66:'rain',67:'rain',
        71:'snow',73:'snow',75:'snow',77:'snow',80:'rain',81:'rain',82:'rain',
        85:'snow',86:'snow',95:'storm',96:'storm',97:'storm',99:'storm'
    };
    const astronomical = ['clear','fair','partly'];
    const wet = ['rain','drizzle','storm'];
    const svg = (name, body, box = '0 0 640 200', aspect = 'none') =>
        '<svg xmlns="http://www.w3.org/2000/svg" focusable="false" class="wx-'+name+
        '" viewBox="'+box+'" preserveAspectRatio="'+aspect+'">'+body+'</svg>';
    const sky = '<defs>'+
        '<linearGradient id="wx-peak" x2="0" y2="1"><stop stop-color="var(--wx-far)"/>'+
        '<stop offset="1" stop-color="var(--wx-base)"/></linearGradient>'+
        '<linearGradient id="wx-face" x2="0.35" y2="1"><stop stop-color="var(--wx-ice)" stop-opacity=".76"/>'+
        '<stop offset="1" stop-color="var(--wx-ice)" stop-opacity=".02"/></linearGradient></defs>';
    const peaks = sky+
        '<path fill="url(#wx-peak)" d="M0 133L54 103 83 119 110 107 149 122 194 106 204 109 229 94 260 121 316 115 351 94 364 98 396 71 420 89 432 90 481 126 503 111 515 115 568 95 600 114 640 93V200H0Z"/>'+
        '<path fill="url(#wx-face)" d="M396 71L366 99 356 120 373 111 386 94 384 106 395 90 406 102 402 88 421 94 434 109 425 91 415 85ZM229 94L208 107 198 127 220 109 225 110 229 102 236 113 245 116Z"/>'+
        '<path fill="var(--wx-mid)" d="M0 125L59 136 101 120 122 127 145 124 201 143 242 133 272 146 299 140 317 142 349 130 371 127 392 119 414 130 438 113 467 120 494 115 553 130 600 112 640 114V200H0Z"/>'+
        '<path fill="var(--wx-base)" d="M0 133L41 136 48 132 89 144 116 141 147 142 167 152 188 150 224 167 268 159 290 164 331 152 368 148 405 130 435 140 470 135 513 145 562 134 581 133 610 125 640 122V200H0Z"/>'+
        '<path fill="var(--wx-ice)" opacity=".30" d="M173 182L219 165 273 161 284 162 253 166 321 166 316 168 270 171 329 173 312 176 252 177 296 180 234 181 267 185 217 186 229 189 173 186Z"/>'+
        '<path fill="#091226" opacity=".66" d="M0 151Q68 119 160 160T311 194Q345 179 407 170T535 144T640 149V200H0Z"/>';
    const defs = '<defs>'+
        '<radialGradient id="wx-corona"><stop stop-color="#fff5c3" stop-opacity=".86"/>'+
        '<stop offset=".48" stop-color="#ffce74" stop-opacity=".36"/><stop offset="1" stop-color="#ffbf8b" stop-opacity="0"/></radialGradient>'+
        '<linearGradient id="wx-sun" x2=".12" y2="1"><stop stop-color="#ffffe9"/><stop offset="1" stop-color="#ffda85"/></linearGradient>'+
        '<linearGradient id="wx-moon" x2=".38" y2=".95"><stop stop-color="#ffffff"/><stop offset="1" stop-color="#bbd5ff"/></linearGradient>'+
        '<linearGradient id="wx-cloud-body" x2=".18" y2="1"><stop stop-color="var(--wx-light)"/><stop offset="1" stop-color="var(--wx-shade)"/></linearGradient></defs>';
    function sun(x,y,r) {
        return '<g transform="translate('+x+' '+y+')">'+
            '<circle class="wx-pulse" fill="url(#wx-corona)" r="'+(r*2.7)+'"/>'+
            '<circle fill="none" stroke="#fff9dc" stroke-opacity=".23" r="'+(r+5)+'"/>'+
            '<circle fill="none" stroke="#fff9dc" stroke-opacity=".17" r="'+(r+11)+'"/>'+
            '<circle fill="url(#wx-sun)" r="'+r+'"/></g>';
    }
    function moon(x,y,r) {
        return '<g transform="translate('+x+' '+y+') scale('+(r/25)+')">'+
            '<circle r="42" fill="#9dbdff" opacity=".05"/><circle r="34" fill="#cde4ff" opacity=".07"/>'+
            '<path fill="url(#wx-moon)" d="M8 -24A25 25 0 1 0 25 5A22 22 0 0 1 8 -24Z"/>'+
            '<path fill="#f3faff" d="M14 -14L16 -9 21 -7 16 -5 14 0 12 -5 7 -7 12 -9Z"/></g>';
    }
    function cloud(x,y,scale,opacity) {
        return '<g transform="translate('+x+' '+y+') scale('+scale+')" opacity="'+opacity+'">'+
            '<path fill="url(#wx-cloud-body)" d="M18 45C-5 45 -5 20 17 20C19 11 30 8 38 12C51 -10 84 -1 85 19C109 11 119 45 95 45Z"/>'+
            '<path fill="var(--wx-light)" d="M12 24Q22 21 24 31Q26 20 39 19Q43 10 54 7Q41 7 38 15Q24 10 19 22Z" opacity=".56"/>'+
            '<path fill="var(--wx-shade)" d="M18 45Q8 45 6 36Q21 39 31 32Q39 30 45 34Q57 19 74 28Q93 21 103 35Q95 45 85 45Z" opacity=".5"/></g>';
    }
    function emblem(kind,night) {
        const clear=kind==='clear',fair=kind==='fair',partly=kind==='partly';
        const orb=night?moon:sun;
        let body=defs;
        if(clear)body+=orb(116,58,27);
        if(fair)body+=orb(110,52,25);
        if(partly)body+=orb(104,45,24);
        if(fair)body+='<g class="wx-drift">'+cloud(110,56,.56,.98)+'</g>';
        if(partly)body+='<g class="wx-drift">'+cloud(81,47,.88,.99)+'</g>';
        if(kind==='fog')body+='<g class="wx-drift">'+cloud(69,26,.92,.75)+'</g>';
        if(['cloudy','drizzle','rain','storm','snow'].indexOf(kind)!==-1) {
            body+='<g class="wx-drift">'+cloud(92,23,.83,.66)+cloud(54,34,1.04,1)+'</g>';
            if(kind==='storm')body+='<path class="wx-bolt" fill="#ffe999" d="M121 60L98 85 112 84 101 106 133 76 117 77 129 60Z"/>';
        }
        if(kind==='fog')body+='<g stroke="#c5e1f4" stroke-linecap="round" stroke-width="3" opacity=".72">'+
            '<path d="M73 80H153M61 88H136M98 96H162"/></g>';
        return svg('emblem',body,'0 0 224 116','xMidYMid meet');
    }
    function stars() {
        let dots='';
        for(let i=0;i<36;i++) {
            dots+='<circle cx="'+((i*139+45)%631)+'" cy="'+(6+(i*61)%119)+'" r="'+(i%5===0?1.5:.85)+'" opacity="'+(.25+(i*7%10)*.07)+'"/>';
        }
        return svg('stars','<g fill="#e1edff">'+dots+'</g>');
    }
    function precipitation(kind,code) {
        const snow=kind==='snow',light=kind==='drizzle';
        const heavy=[55,57,65,67,75,82,86,97,99].indexOf(code)!==-1;
        const count=light?30:snow?(heavy?57:37):(heavy?68:46);
        let marks='';
        for(let i=0;i<count;i++) {
            const x=(i*173+7+(i*i*11)%67)%640,y=(i*97+3+(i*i*5)%41)%200;
            const size=.6+(i%5)*.24;
            marks+=snow?'<circle cx="'+x+'" cy="'+y+'" r="'+size+'" opacity="'+(.42+size*.31)+'"/>':
                '<path d="M'+x+' '+y+'l-'+(light?1.1:2.7)+' '+(light?5:Math.round(8+size*5))+'" opacity="'+(.25+size*.26)+'"/>';
        }
        const attrs=snow?'fill="#e1f4ff"':'stroke="#cce9ff" stroke-width="1.25" stroke-linecap="round"';
        return svg('fall','<g '+attrs+'><g>'+marks+'</g><g transform="translate(0 200)">'+marks+'</g></g>','0 0 640 400');
    }
    function render(data) {
        const scene=document.getElementById('weatherScene');
        if(!scene)return;
        const w=data||{};
        const code=Number.isInteger(w.code)?w.code:w.weather_code;
        const valid=Number.isInteger(code)&&Object.prototype.hasOwnProperty.call(kinds,code);
        const kind=valid?kinds[code]:'unknown';
        const night=valid&&(w.day===false || w.day===0 || w.is_day===0);
        const key=kind+'-'+(night?'night':'day')+'-'+(valid?code:'x');
        if(scene.getAttribute('data-scene')===key)return;
        scene.setAttribute('data-scene',key);
        scene.setAttribute('data-weather',kind);
        scene.setAttribute('data-night',night?'true':'false');
        let html='';
        if(night && astronomical.indexOf(kind)!==-1)html+=stars();
        if(kind!=='unknown')html+=emblem(kind,night);
        html+=svg('ranges',peaks);
        if(kind==='fog')html+='<i class="wx-mist"></i>';
        if(wet.indexOf(kind)!==-1 || kind==='snow')html+=precipitation(kind,code);
        scene.innerHTML=html+'<i class="wx-protect"></i>';
    }
    window.RoadDeckWeather={render:render,update:render};
    if(document.addEventListener)document.addEventListener('visibilitychange',()=>{
        const scene=document.getElementById('weatherScene');
        if(scene)scene.classList.toggle('wx-paused',document.hidden);
    });
})();
