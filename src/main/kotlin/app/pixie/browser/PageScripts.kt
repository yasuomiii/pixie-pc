package app.pixie.browser

import app.pixie.ai.AppJson

/** Die Skripte, mit denen Pixie eine Webseite liest und bedient. Als reine Texte, damit sie sich in jedem Browser prüfen lassen. */
object PageScripts {
    private const val PART = 3500

    /** Jeder Teil umfasst [PART] Zeichen Text und 60 Elemente. Die Nummern laufen über alle Teile durch. */
    fun read(part: Int) = """(function(){var P=${part - 1},T=$PART,E=60;var out=[];var n=0;var els=document.querySelectorAll('a[href],button,input,select,textarea,[role=button],[onclick]');
for(var i=0;i<els.length;i++){var e=els[i];var r=e.getBoundingClientRect();if(r.width<2||r.height<2)continue;var st=getComputedStyle(e);if(st.visibility==='hidden'||st.display==='none')continue;
n++;e.setAttribute('data-pixie-id',String(n));if(n<=P*E||n>(P+1)*E)continue;var tag=e.tagName.toLowerCase();var type=(e.getAttribute('type')||'').toLowerCase();
var label=(e.getAttribute('aria-label')||e.innerText||e.value||e.getAttribute('placeholder')||e.getAttribute('title')||e.getAttribute('name')||'').trim().replace(/\s+/g,' ').slice(0,80);
out.push({i:n,t:tag,ty:type,l:label,n:(e.getAttribute('name')||'').slice(0,30),h:(tag==='a'?(e.getAttribute('href')||'').slice(0,100):''),v:((tag==='input'||tag==='textarea')&&type!=='password'?(e.value||'').slice(0,40):'')});}
var all=(document.body?document.body.innerText:'').replace(/\s+/g,' ');
function vis(e){var r=e.getBoundingClientRect();return r.width>20&&r.height>8;}
var cap=[].some.call(document.querySelectorAll('iframe[src*=captcha],iframe[src*="challenges.cloudflare"],iframe[title*=captcha i],.g-recaptcha,.h-captcha,.cf-turnstile'),function(e){return vis(e)&&!/size=invisible/.test(e.src||'')});
var pw=[].some.call(document.querySelectorAll('input[type=password]'),vis);
return JSON.stringify({title:document.title,url:location.href,text:all.slice(P*T,(P+1)*T),parts:Math.max(1,Math.ceil(all.length/T),Math.ceil(n/E)),cap:cap,pw:pw,els:out});})()"""

    fun type(index: Int, text: String): String {
        val esc = AppJson.encodeToString(kotlinx.serialization.serializer<String>(), text)
        return """(function(){var e=document.querySelector('[data-pixie-id="$index"]');if(!e)return 'missing';e.focus();
if(e.tagName==='SELECT'){var want=$esc.trim().toLowerCase();var o=[].find.call(e.options,function(x){return x.text.trim().toLowerCase()===want||x.value.toLowerCase()===want})||[].find.call(e.options,function(x){return x.text.toLowerCase().indexOf(want)>=0});
if(!o)return 'Möglich: '+[].slice.call(e.options,0,25).map(function(x){return x.text.trim()}).join(', ');e.value=o.value;e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));return 'ok';}
var p=e.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
var s=Object.getOwnPropertyDescriptor(p,'value');if(s&&s.set){s.set.call(e,$esc);}else{e.value=$esc;}e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));return 'ok';})()"""
    }

    /** Holt ein Element in die Mitte, umrandet es kurz und meldet, wo es im sichtbaren Ausschnitt liegt (Anteile von 0 bis 1). Nur zum Zuschauen. */
    fun point(index: Int) = """(function(){var e=document.querySelector('[data-pixie-id="$index"]');if(!e)return '';e.scrollIntoView({block:'center',inline:'nearest',behavior:'instant'});
var o=e.style.outline,f=e.style.outlineOffset;e.style.outline='3px solid #3B9BEA';e.style.outlineOffset='2px';setTimeout(function(){e.style.outline=o;e.style.outlineOffset=f;},1200);
var r=e.getBoundingClientRect(),v=window.visualViewport||{offsetLeft:0,offsetTop:0,width:innerWidth,height:innerHeight};
return ((r.left+r.width/2-v.offsetLeft)/v.width).toFixed(4)+' '+((r.top+r.height/2-v.offsetTop)/v.height).toFixed(4);})()"""

    /** Enter in einem Suchfeld. Reagiert die Seite nicht selbst, wird ihr Suchformular abgeschickt. */
    fun enter(index: Int) = """(function(){var e=document.querySelector('[data-pixie-id="$index"]');if(!e)return '';var o={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true};
var go=e.dispatchEvent(new KeyboardEvent('keydown',o));e.dispatchEvent(new KeyboardEvent('keyup',o));if(go&&e.form){if(e.form.requestSubmit)e.form.requestSubmit();else e.form.submit();}return 'ok';})()"""

    /** Pixies Mauszeiger in der Seite: gleitet zur Stelle, zeigt beim Klick einen Ring und verschwindet wieder. Reine Anzeige, nichts reagiert darauf. */
    fun cursor(fromX: Float, fromY: Float, x: Float, y: Float) = """(function(ax,ay,bx,by){
var W=innerWidth,H=innerHeight,N='http://www.w3.org/2000/svg',old=document.querySelector('pixie-zeiger');if(old)old.remove();
var h=document.createElement('pixie-zeiger');h.setAttribute('aria-hidden','true');var s=h.style;s.position='fixed';s.left='0';s.top='0';s.width='0';s.height='0';s.zIndex='2147483647';s.pointerEvents='none';
var r=h.attachShadow({mode:'closed'});
function el(n,a){var e=document.createElementNS(N,n);for(var k in a)e.setAttribute(k,a[k]);return e}
var v=el('svg',{width:80,height:80,viewBox:'-40 -40 80 80'});v.style.position='absolute';v.style.left='-40px';v.style.top='-40px';v.style.overflow='visible';
var c=el('circle',{r:26,fill:'none',stroke:'#3B9BEA','stroke-width':3,opacity:0});
var p=el('path',{d:'M0 0V21.5L5.5 16.6L9.1 24.7L12.7 23.1L9.2 15.2L16.1 14.8Z',fill:'#fff',stroke:'#16161C','stroke-width':1.8,'stroke-linejoin':'round'});
v.appendChild(c);v.appendChild(p);r.appendChild(v);document.documentElement.appendChild(h);
function t(x,y){return 'translate('+x*W+'px,'+y*H+'px)'}
v.animate([{transform:t(ax,ay)},{transform:t(bx,by)}],{duration:480,easing:'cubic-bezier(.2,.8,.2,1)',fill:'forwards'});
c.animate([{transform:'scale(.2)',opacity:1},{transform:'scale(1)',opacity:0}],{delay:540,duration:520,easing:'ease-out'});
setTimeout(function(){h.remove()},4000);return 'ok'})($fromX,$fromY,$x,$y)"""

    const val HIDE_CURSOR = "(function(){var h=document.querySelector('pixie-zeiger');if(h)h.remove();return 'ok'})()"
}
