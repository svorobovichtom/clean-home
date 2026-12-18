/* Проверка геометрии: меряет то, что реально нарисовано, а не то, что задумано в CSS.
   R — подсветить нарушения на сцене; audit() в консоли — список.

   1. Углы. Элемент со скруглением, стоящий у угла контейнера со скруглением, должен иметь
      одинаковые отступы по обе стороны угла (dx = dy) и скругление = скругление контейнера − отступ.
   2. Зазоры. Зазор (gap) внутри блока не больше его внутреннего отступа.
   3. Шаг 4. Скругления, отступы и зазоры кратны 4.
   4. Левый край. На открытой странице панели текст заголовков, строк и блоков начинается с одной линии.

   Элементы под увеличением (фокус, scale) пропускаются: их размеры искажены намеренно.
   «Пилюля» (скругление = половине высоты) по центру строки, как переключатель, правилу угла не подчиняется;
   пилюля в углу карточки — подчиняется. Линии тоньше 8 (полоса прогресса) не проверяются.
   Проверка самой проверки: верни старую ошибку (например --r-cc: 40px в «Чистой») — она должна загореться. */
(function(){
const NEAR=40;          // ближе этого к углу — считаем, что элемент стоит в углу
const EPS=1.01;
const SKIP_TAGS=new Set(['svg','path','circle','rect','g','i','b','br']);

function scaleOf(tf){if(!tf||tf==='none')return 1;const m=tf.match(/matrix\(([^)]+)\)/);if(!m)return 1;const [a,b]=m[1].split(',').map(parseFloat);return Math.hypot(a,b)}

function audit(){
 const stage=document.getElementById('stage'), S=stage.getBoundingClientRect(), k=S.width/1920;
 const box=e=>{const b=e.getBoundingClientRect();return{l:(b.left-S.left)/k,t:(b.top-S.top)/k,r:(b.right-S.left)/k,b:(b.bottom-S.top)/k,w:b.width/k,h:b.height/k}};
 const cs=e=>getComputedStyle(e);
 const shown=e=>{if(!e.getClientRects().length)return false;for(let x=e;x&&x!==stage;x=x.parentElement){const c=cs(x);if(+c.opacity<.05||c.visibility==='hidden'||c.display==='none')return false}return true};
 const scaled=e=>{for(let x=e;x&&x!==stage;x=x.parentElement)if(Math.abs(scaleOf(cs(x).transform)-1)>.001)return true;return false};
 const name=e=>(e.id?'#'+e.id:'')+(e.classList.length?'.'+[...e.classList].join('.'):'')||e.tagName.toLowerCase();
 const out=[];const bad=(e,msg)=>out.push({el:e,what:name(e),msg});

 const all=[...stage.querySelectorAll('*')].filter(e=>!SKIP_TAGS.has(e.tagName.toLowerCase())&&e.id!=='audit'&&!e.closest('#audit,#guides'));
 const vis=all.filter(e=>shown(e)&&!scaled(e));

 // 1. углы
 const CORNERS=[['TopLeft','l','t'],['TopRight','r','t'],['BottomLeft','l','b'],['BottomRight','r','b']];
 for(const e of vis){
  const ce=cs(e), be=box(e);
  if(Math.min(be.w,be.h)<=8)continue;                       // линии (полоса прогресса): нужного скругления у них быть не может
  const pill=parseFloat(ce.borderTopLeftRadius)>=Math.min(be.w,be.h)/2-.5;   // скругление на всю высоту
  for(const [c,x,y] of CORNERS){
   const re=parseFloat(ce[`border${c}Radius`]);if(!(re>0))continue;
   let a=e.parentElement;while(a&&a!==stage&&!(parseFloat(cs(a)[`border${c}Radius`])>0))a=a.parentElement;
   if(!a||a===stage)continue;
   const ba=box(a), ra=parseFloat(cs(a)[`border${c}Radius`]);
   const dx=Math.abs(be[x]-ba[x]), dy=Math.abs(be[y]-ba[y]);
   if(dx>NEAR||dy>NEAR)continue;
   // пилюля по центру строки (переключатель) — не в углу, правило не про неё; пилюля, прижатая к углу (бейдж), — про неё
   if(pill&&(Math.abs((be.t+be.b)/2-(ba.t+ba.b)/2)<=EPS||Math.abs((be.l+be.r)/2-(ba.l+ba.r)/2)<=EPS))continue;
   if(Math.abs(dx-dy)>EPS){bad(e,`corner ${c}: insets to ${name(a)} differ, ${dx.toFixed(0)} and ${dy.toFixed(0)}`);continue}
   const want=ra-dx;
   if(Math.abs(re-want)>EPS)bad(e,`corner ${c}: radius ${re}, should be ${ra} − ${dx.toFixed(0)} = ${want.toFixed(0)} (container ${name(a)})`);
  }
 }
 // 2–3. зазоры и шаг 4 — только в интерфейсе (панель, шапка, док), не в логотипах
 for(const e of vis){
  if(!e.closest('#cc,header,.dock,#toast'))continue;
  const c=cs(e);
  const pads=['Top','Right','Bottom','Left'].map(s=>parseFloat(c['padding'+s]));
  const gaps=[parseFloat(c.rowGap),parseFloat(c.columnGap)].filter(v=>v>0);
  const rr=parseFloat(c.borderTopLeftRadius), pill=rr>=Math.min(e.offsetWidth,e.offsetHeight)/2;   // «пилюля»: скругление на всю высоту
  for(const v of [...pads,...gaps,pill?0:rr])if(v>0&&Math.abs(v/4-Math.round(v/4))>.01){bad(e,`value ${v} is not a multiple of 4`);break}
  if(gaps.length&&/(flex|grid)/.test(c.display)){
   let p=e;while(p&&p!==stage&&!['Top','Right','Bottom','Left'].some(s=>parseFloat(cs(p)['padding'+s])>0))p=p.parentElement;
   if(p&&p!==stage){const pc=cs(p),pm=Math.min(...['Top','Right','Bottom','Left'].map(s=>parseFloat(pc['padding'+s])).filter(v=>v>0));
    const g=Math.max(...gaps);if(g>pm+EPS)bad(e,`gap ${g} is larger than the padding ${pm} of ${name(p)}`)}
  }
 }
 // 4. левый край текста на открытой странице панели
 const page=document.querySelector('#cc .page.on');
 if(page&&shown(page)){
  const pb=box(page), inner=pb.l+parseFloat(cs(page).paddingLeft);
  const lines=[...page.querySelectorAll('.plab,.row,.wq,.mod,.pnote')].filter(e=>shown(e)&&!scaled(e)&&Math.abs(box(e).l-inner)<EPS)
   .map(e=>({e,x:box(e).l+parseFloat(cs(e).paddingLeft)}));
  const xs=[...new Set(lines.map(o=>Math.round(o.x)))];
  if(xs.length>1){const main=xs.sort((a,b)=>lines.filter(o=>Math.round(o.x)===b).length-lines.filter(o=>Math.round(o.x)===a).length)[0];
   for(const o of lines)if(Math.abs(o.x-main)>EPS)bad(o.e,`text starts ${Math.round(o.x-pb.l)} from the page edge, the rest at ${Math.round(main-pb.l)}`)}
 }
 return out;
}

function show(on){
 const stage=document.getElementById('stage');let L=document.getElementById('audit');
 if(L)L.remove();if(!on)return [];
 const res=audit(), S=stage.getBoundingClientRect(), k=S.width/1920;
 L=document.createElement('div');L.id='audit';L.style.cssText='position:absolute;inset:0;pointer-events:none;z-index:20';
 for(const r of res){const b=r.el.getBoundingClientRect();const d=document.createElement('div');
  d.style.cssText=`position:absolute;left:${(b.left-S.left)/k}px;top:${(b.top-S.top)/k}px;width:${b.width/k}px;height:${b.height/k}px;outline:2px solid #ff3b30;border-radius:${getComputedStyle(r.el).borderTopLeftRadius}`;
  const t=document.createElement('span');t.textContent=r.msg;t.style.cssText='position:absolute;left:0;top:100%;margin-top:4px;background:#ff3b30;color:#fff;font:600 14px/20px Inter,system-ui;padding:2px 6px;border-radius:4px;white-space:nowrap';
  d.appendChild(t);L.appendChild(d)}
 const ok=document.createElement('div');ok.textContent=res.length?`Issues: ${res.length}`:'Geometry OK';
 ok.style.cssText=`position:absolute;left:24px;bottom:24px;padding:8px 16px;border-radius:20px;font:600 18px/24px Inter,system-ui;color:#fff;background:${res.length?'#ff3b30':'#248a3d'}`;
 L.appendChild(ok);stage.appendChild(L);
 console.table(res.map(r=>({element:r.what,issue:r.msg})));
 return res;
}
window.audit=()=>audit().map(r=>`${r.what}: ${r.msg}`);
/* auditAll(): все экраны прототипа в обеих темах + самопроверка (вносит известные ошибки и ждёт, что они загорятся).
   Запуск: await auditAll() в консоли. Опирается на глобальные переменные прототипа (zone, cc, render…). */
window.auditAll=async()=>{
 const ev=k=>document.dispatchEvent(new KeyboardEvent('keydown',{key:k})), w=ms=>new Promise(r=>setTimeout(r,ms)), st=document.getElementById('stage');
 const SEQ={home:[],panel:['ArrowUp','Enter'],inputs:['ArrowUp','Enter','Enter'],motion:['ArrowUp','Enter','Enter','ArrowDown','ArrowDown','ArrowDown','ArrowDown','ArrowDown','ArrowRight'],ambilight:['ArrowUp','Enter','ArrowRight','Enter'],wifi:['ArrowUp','Enter','ArrowDown','ArrowDown','Enter'],
  cont:['ArrowDown','ArrowRight'],posters:['ArrowDown','ArrowDown','ArrowRight'],apps:['ArrowDown','ArrowDown','ArrowDown'],ps5:['p']};
 const go=async keys=>{psOn=false;cc=null;zone='dock';di=0;gi=0;ci=0;ni=0;mi=0;capi=1;render();await w(500);for(const k of keys){ev(k);await w(120)}await w(800)};
 const start=st.classList.contains('clean')?'clean':'classic', issues={};let screens=0;
 for(const th of ['clean','classic']){if((st.classList.contains('clean')?'clean':'classic')!==th){ev('t');await w(1500)}
  for(const [n,keys] of Object.entries(SEQ)){await go(keys);screens++;const a=window.audit();if(a.length)issues[th+'/'+n]=a}}
 if((st.classList.contains('clean')?'clean':'classic')!=='clean'){ev('t');await w(1500)}
 const self={};const inject=async(name,keys,sel,css)=>{await go(keys);const e=document.querySelector(sel);const old=e.style.cssText;e.style.cssText+=';'+css;await w(150);self[name]=audit().length>0;e.style.cssText=old};
 await inject('panel radius 40 instead of 32',SEQ.panel,'#cc','border-radius:40px');
 await inject('QR with radius 8',SEQ.wifi,'#pg_wifi .qr','border-radius:8px');
 await inject('PS5 badge with radius 8',SEQ.ps5,'#psb .pl','border-radius:8px');
 if(start!=='clean'){ev('t');await w(1500)}
 await go([]);
 const blind=Object.entries(self).filter(([,v])=>!v).map(([k])=>k);
 return {screens,issues,selfCheck:blind.length?'MISSED: '+blind.join(', '):'all planted mistakes caught'};
};
let on=false;
document.addEventListener('keydown',e=>{if(e.key.length===1&&'rRкК'.includes(e.key)){on=!on;show(on)}else if(on)setTimeout(()=>show(true),450)});
})();
