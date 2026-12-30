// `data` is the archive's catalogue. `look` holds what tools/build_viewer.py adds from the TV app's folder:
// title pictures, shapes and turns. Both refer to pictures by their place in the two base64 blocks.
const $=s=>document.getElementById(s),content=$('content'),box=$('box'),stage=$('stage'),albums=data.albums;
const pictures=$('pictures').textContent,large=$('large').textContent;
const labels={Foto:['Foto','Fotos'],Film:['Film','Filme'],Ton:['Tonaufnahme','Tonaufnahmen'],Dokument:['Dokument','Dokumente'],Album:['Album','Alben'],Datei:['Datei','Dateien']};
const human=n=>n.toLocaleString('de-DE'),count=(n,k)=>human(n)+'\u00a0'+labels[k][+(n!==1)];
const counts=t=>Object.keys(labels).filter(k=>t[k]).map(k=>count(t[k],k)).join(' · ');
const html=s=>String(s??'').replace(/[<>&"']/g,c=>'&#'+c.charCodeAt(0)+';');
const norm=x=>String(x).toLowerCase().replaceAll('ß','ss').normalize('NFD').replace(/[\u0300-\u036f]/g,'').replace(/([aou])e/g,'$1').replace(/[^a-z0-9]+/g,' ').trim();
const day=s=>!s?'':s.length===10?s.slice(8)+'.'+s.slice(5,7)+'.'+s.slice(0,4):s.length===7?s.slice(5,7)+'/'+s.slice(0,4):s;
const range=(s,t)=>s===t?day(s):day(s)+' – '+day(t);
const period=a=>{const base=range(a[3],a[4])||a[1];return a[7]?.some(r=>r[15]==='ca')?base+(a[7].every(r=>r[15]==='ca')?' · geschätzt':' · teils geschätzt'):base};
const size=n=>n>1e9?(n/1e9).toLocaleString('de-DE',{maximumFractionDigits:2})+' GB':n>1e6?(n/1e6).toLocaleString('de-DE',{maximumFractionDigits:1})+' MB':human(Math.ceil(n/1000))+' kB';
const duration=s=>[Math.floor(s/3600)||null,Math.floor(s/60)%60,Math.floor(s%60)].filter(x=>x!==null).map((x,i)=>i?String(x).padStart(2,'0'):x).join(':');
const local=p=>'./'+p.split('/').map(encodeURIComponent).join('/');
const newTab=' target="_blank" rel="noopener noreferrer"';
const links=p=>'<div class="files"><a class="button"'+newTab+' href="'+local(p)+'">Datei öffnen</a><a class="button"'+newTab+' href="'+local(p.slice(0,p.lastIndexOf('/')))+'/">Albumordner</a></div><span class="fine">'+html(p.split('/').pop())+'</span>';
const owner=new Map();for(const a of albums)for(const r of a[7])owner.set(r,a);
// A picture's shape and turn, a film's still, and whether the page may pick it by itself.
const shape=r=>look.items[r[3]]||[1.5];
const uri=(block,at,n,webp=1)=>'data:image/'+(webp?'webp':'jpeg')+';base64,'+block.slice(at,at+n);
const turned=(src,degrees,extra='')=>'<img alt="" decoding="async" src="'+src+'"'+(degrees%180?' class="quarter"':'')+(degrees?' style="rotate:'+degrees+'deg"':'')+extra+'>';
const element=markup=>{const holder=document.createElement('div');holder.innerHTML=markup;return holder.firstElementChild};
const still=r=>shape(r)[2]&&uri(large,...shape(r)[2]);
// The small previews were cut from the files without the turn the camera recorded.
const preview=r=>still(r)?turned(still(r),0):r[12]?turned(uri(pictures,...r[12]),(((shape(r)[1]||0)-r[11]*90)%360+360)%360):'';
const coll=new Intl.Collator('de',{numeric:true});
const when=r=>r[2]?(r[15]==='ca'?'ca. ':r[15]==='album'?'Album · ':r[15]==='pdf'?'PDF · ':r[15]==='dateiname'?'Dateiname · ':'')+day(r[2]):'Ohne Datum';
const yearName=y=>/^\d/.test(y)?y:'Ohne Jahr';
const isSlide=r=>/^Dia [0-9]{3}/.test(r[1]);
const searchable=albums.map(a=>[norm(a.slice(0,3).join(' ')),a[7].map(r=>norm(r.slice(0,7).join(' ')+' '+r[9]+' '+(r[14]||[]).join(' ')+' '+r[16].join(' ')+' '+r[17]+' '+(r[18]||'')+' '+(r[19]||'')+' '+when(r)))]);
const sum=rs=>{const t={};for(const r of rs)t[r[0]]=(t[r[0]]||0)+1;return t};
const totals=sum(albums.flatMap(a=>a[7]));
const sortDate=a=>a[3]||a[0].split('/')[1]?.match(/^[0-9]{4}-[0-9]{2}/)?.[0]||a[1]+'-99';

// What the page shows: the overview, one album (chosen), or all hits in one wall (flat), if need be of one year.
let type='',chosen=-1,flat=false,year='',limit=120,shown=[],idx=0,previous=0,searchTimer=0;

function init(){
 history.scrollRestoration='manual';history.replaceState(null,'');
 $('totals').textContent=count(albums.length,'Album')+' · '+counts(totals);
 $('foot').textContent=human(owner.size+data.extra.length)+' Dateien im Archiv · Prüfsummen in medien.sha256';
 for(const k of ['','Foto','Film','Ton','Dokument','Dias','weitere']){
  if(k==='weitere'?!data.extra.length:k==='Dias'?!albums.some(a=>a[7].some(isSlide)):k&&!totals[k])continue;
  const b=document.createElement('button');b.textContent=k==='Dias'?'Dias':k==='weitere'?'Projekte':k?labels[k][1]:'Alles';b.dataset.kind=k;$('kinds').append(b)
 }
 const perYear=new Map();
 for(const a of albums)perYear.set(a[1],(perYear.get(a[1])||0)+a[7].length);
 const most=Math.max(...perYear.values());
 for(const y of [...perYear.keys()].sort(coll.compare)){
  const b=document.createElement('button');b.dataset.year=y;b.textContent=yearName(y);b.title=count(perYear.get(y),'Datei');
  b.style.setProperty('--h',Math.max(2,Math.round(26*Math.sqrt(perYear.get(y)/most)))+'px');$('years').append(b)
 }
 heroes();controls();reader();draw();
 new ResizeObserver(()=>document.documentElement.style.setProperty('--sticky',(getComputedStyle($('bar')).position==='sticky'?$('bar').offsetHeight:0)+'px')).observe($('bar'))
}
function heroes(){
 const show=n=>{
  const [at,length,album]=look.heroes[n],a=albums[album],img=new Image();
  img.alt='';img.style.objectPosition=look.covers[album][2]+'% '+look.covers[album][3]+'%';img.src=uri(large,at,length);
  img.decode().then(()=>{
   $('photos').append(img);img.offsetWidth;img.className='on';
   for(const old of $('photos').querySelectorAll('img'))if(old!==img){old.className='';setTimeout(()=>old.remove(),1700)}
   $('where').textContent=a[2]+' · '+yearName(a[1]);$('where').dataset.album=album
  })
 };
 if(!look.heroes.length){$('where').remove();return}
 let n=Math.floor(Math.random()*look.heroes.length);show(n);
 setInterval(()=>{if(!document.hidden&&!box.open&&scrollY<innerHeight/2)show(n=(n+1)%look.heroes.length)},9000)
}
const pageTo=y=>scrollTo({top:y,behavior:'instant'});
// The sticky bar has no fixed place itself, so measure from what follows it.
const toBar=()=>pageTo($('bar').nextElementSibling.offsetTop-$('bar').offsetHeight);
// The browser's back button leaves an album or a photo instead of the page.
function enter(change){
 clearTimeout(searchTimer);
 if(chosen<0&&!flat&&type!=='Dias')previous=scrollY;
 if(history.state!=='list')history.pushState('list','');
 change();draw();toBar()
}
function overview(y=previous){chosen=-1;flat=false;year='';if(type==='Dias')type='';draw();pageTo(y)}
function openAt(n){idx=n;view();if(!box.open){history.pushState('photo','');box.showModal()}}
addEventListener('popstate',e=>{
 if(box.open){if(e.state!=='photo')box.close();return}
 if(!e.state&&(chosen>=0||flat||type==='Dias'))overview()
});

function draw(again=false){
 if(!again)limit=120;
 const terms=norm($('q').value).split(' ').filter(Boolean),order=$('order').value,extra=type==='weitere';
 for(const b of $('kinds').children)b.setAttribute('aria-pressed',String(b.dataset.kind===type));
 $('more').replaceChildren();$('heading').innerHTML='';shown=[];
 if(extra){
  const rows=data.extra.filter(r=>terms.every(t=>norm(r.join(' ')).includes(t)));
  if(order==='new')rows.reverse();
  $('heading').innerHTML='<h2>Projekte</h2>';$('result').textContent=count(rows.length,'Datei');
  content.innerHTML=rows.slice(0,limit).map(r=>'<div class="line"><p><a'+newTab+' href="'+local(r[2])+'">'+html(r[2])+'</a></p><p class="fine">'+html(r[0])+' · '+size(r[4])+' · früher '+html(r[1])+(r[3]?' · Hauptdatei '+html(r[3]):'')+'</p></div>').join('');
  showMore(rows.length);markYears(null);return
 }
 let groups=[];
 albums.forEach((a,i)=>{
  if((chosen!==-1&&chosen!==i)||(year&&a[1]!==year))return;
  const [common,rows]=searchable[i],need=terms.filter(t=>!common.includes(t));
  const hits=a[7].filter((r,j)=>(!type||type===r[0]||(type==='Dias'&&isSlide(r)))&&need.every(t=>rows[j].includes(t)));
  if(hits.length)groups.push({i,a,hits})
 });
 markYears(new Set(groups.map(g=>g.a[1])));
 if(!groups.length){$('result').textContent='';content.innerHTML='<p class="empty">Nichts gefunden. Versuche einen anderen Suchbegriff.</p>';return}
 const direction=order==='new'?-1:1;
 groups.sort((x,y)=>order==='name'?coll.compare(x.a[2],y.a[2]):(x.a[1]==='Undatiert')-(y.a[1]==='Undatiert')||direction*coll.compare(sortDate(x.a)+' '+x.a[0],sortDate(y.a)+' '+y.a[0]));
 if(chosen>=0||flat||type==='Dias')wall(groups,order,direction);else timeline(groups,order,terms.length>0||type!=='')
}
function timeline(groups,order,filtered){
 const files=groups.reduce((s,g)=>s+g.hits.length,0);
 $('result').innerHTML=filtered?html(count(files,'Datei')+' in '+(groups.length===1?'einem Album':human(groups.length)+' Alben'))+' · <button class="link" id="browse">Alle durchblättern</button>':'';
 if(filtered)$('browse').onclick=()=>enter(()=>{flat=true});
 let markup='',section=null;
 for(const {a,i,hits} of groups){
  const name=order==='name'?'':a[1];
  if(name!==section){
   markup+=(section===null?'':'</div></div>')+'<div class="period"'+(name?' data-year="'+html(name)+'"><header><h3>'+html(yearName(name))+'</h3><button class="link" data-whole="'+html(name)+'">Ganzes Jahr</button></header>':'>')+'<div class="albums">';section=name
  }
  const cover=look.covers[i],choice=hits.length!==a[7].length&&!hits.some(r=>r[3]===cover?.[4])?hits.find(r=>r[12]):null;
  const image=choice?preview(choice):cover?turned(uri(large,cover[0],cover[1]),0,' loading="lazy" style="object-position:'+cover[2]+'% '+cover[3]+'%"'):'';
  markup+='<button class="album" data-album="'+i+'"><div class="art"'+(choice?.[0]==='Foto'?' data-src="'+html(choice[3])+'"':'')+'>'+image+'</div><h4>'+html(a[2])+'</h4><span class="fine">'+html(period(a))+' · '+counts(sum(hits))+'</span></button>'
 }
 content.innerHTML='<div class="timeline">'+markup+'</div></div></div>';
 for(const s of content.querySelectorAll('.period'))s.style.setProperty('--n',s.lastElementChild.childElementCount);
 sharpen();follow()
}
function wall(groups,order,direction){
 const single=chosen>=0,a=single?groups[0].a:null;
 shown=groups.flatMap(g=>g.hits);
 if(type==='Dias')shown.sort((x,y)=>coll.compare(x[1],y[1]));
 else if(order==='name')shown.sort((x,y)=>coll.compare(x[1],y[1]));
 else{
  const key=r=>(r[2]||'zz')+' '+(r[2]&&r[10].startsWith(r[2])?r[10]:'');
  if(!single)shown.sort((x,y)=>coll.compare(key(x),key(y)));
  if(direction<0)shown.reverse().sort((x,y)=>!x[2]-!y[2])
 }
 const photos=shown.filter(r=>r[0]==='Foto').length;
 const title=single?a[2]:type==='Dias'?'Dias in Reihenfolge':year?yearName(year):'Alle Treffer';
 $('heading').innerHTML='<button id="back">← Alle Alben</button><h2>'+html(title)+'</h2><p>'+(single?html(period(a))+' · ':'')+counts(sum(shown))+'</p><div class="actions">'+(photos>1?'<button id="run" class="button main">Diashow</button>':'')+(single?'<a class="button"'+newTab+' href="'+local(a[0])+'/">Albumordner</a>':'')+'</div>';
 $('result').textContent='';
 $('back').onclick=()=>history.state==='list'?history.back():overview();
 if(photos>1)$('run').onclick=()=>{openAt(shown.findIndex(r=>r[0]==='Foto'));setPlaying(true)};
 // Headings inside the wall: an album's chapters, or else its days.
 const parts=new Map(),chapters=single&&new Set(shown.map(r=>r[19]).filter(Boolean)).size>1,dated=order!=='name'&&type!=='Dias';
 const partOf=r=>chapters?r[2]+'|'+(r[19]||''):r[2]?.length===10&&r[15]!=='ca'&&r[15]!=='album'?r[2]:'';
 if(dated)shown.forEach((r,j)=>{
  const key=partOf(r);let part=parts.get(key);
  if(!part)parts.set(key,part={first:j,n:0,title:chapters?r[19]||'':'',date:r[2]});
  part.n++;if(!chapters&&single&&!part.title)part.title=r[6].split('Themen der Bildserie vom selben Tag · ')[1]||''
 });
 const split=parts.size>1&&parts.size<=shown.length/2;
 if(split){
  const jump=document.createElement('select');jump.setAttribute('aria-label',chapters?'Zum Kapitel springen':'Zum Tag springen');
  jump.add(new Option(chapters?'Zum Kapitel …':'Zum Tag …',''));
  for(const p of parts.values())jump.add(new Option([day(p.date)||'Ohne Datum',p.title,p.n].filter(Boolean).join(' · '),p.first));
  jump.onchange=()=>{
   const j=+jump.value;jump.value='';
   if(j>=limit){limit=j+120;draw(true)}
   const target=content.querySelector('[data-file="'+j+'"]');target.previousElementSibling.scrollIntoView();scrollBy({top:-$('bar').offsetHeight,behavior:'instant'})
  };
  $('heading').lastElementChild.append(jump)
 }
 let last=null;
 content.innerHTML='<div class="wall">'+shown.slice(0,limit).map((r,j)=>{
  const part=split?partOf(r):null,p=part!==last&&parts.get(part);last=part;
  const name=r[3].split('/').pop(),own=owner.get(r),time=r[10]&&r[2]&&r[10].slice(0,10)===r[2]?r[10].slice(11,16)+' Uhr':'';
  const text=r[1]!==own[2]?r[1]:time||(single?name:own[2]);
  const ar=Math.min(3,Math.max(.55,shape(r)[0]||1.5));
  return (p?(j?'<i></i>':'')+'<h3>'+(html(p.title&&chapters?p.title:day(p.date)||'Ohne Datum')+(p.title?'<small>'+html(chapters?day(p.date):p.title)+'</small>':''))+'</h3>':'')
   +'<button class="media" data-file="'+j+'" style="--ar:'+ar+'" title="'+html(r[1])+'"><div class="art"'+(r[0]==='Foto'?' data-src="'+html(r[3])+'"':'')+'>'+(preview(r)||'<span>'+labels[r[0]][0]+'</span>')+(r[7]?'<span class="length">'+(r[0]==='Film'?'Film ':'Ton ')+duration(r[7])+'</span>':'')+'</div><span class="name">'+html(text)+'</span>'+(split&&!chapters?'':'<span class="fine">'+html(when(r))+'</span>')+'</button>'
 }).join('')+'</div>';
 showMore(shown.length);sharpen();follow()
}
function showMore(total){
 if(total<=limit)return;
 const b=document.createElement('button');b.textContent='Weitere anzeigen · noch '+human(total-limit);
 b.onclick=()=>{limit+=120;draw(true)};$('more').append(b)
}

// The small previews appear at once. What is on screen then loads its original, a few at a time.
let waiting=[],loading=0;
const seen=new IntersectionObserver(entries=>{
 for(const e of entries){
  if(e.isIntersecting)waiting.push(e.target);else waiting=waiting.filter(x=>x!==e.target)
 }
 feed()
},{rootMargin:'150px'});
function sharpen(){seen.disconnect();waiting=[];for(const el of content.querySelectorAll('.art[data-src]'))seen.observe(el)}
function feed(){
 while(loading<4&&waiting.length){
  const el=waiting.shift(),path=el.dataset.src;seen.unobserve(el);
  if(!el.isConnected)continue;
  loading++;
  const img=element(turned(local(path),look.items[path]?.[1]||0));
  img.decode().then(()=>{if(el.isConnected){const old=el.querySelector('img');old?old.replaceWith(img):el.prepend(img)}},()=>{}).finally(()=>{loading--;feed()})
 }
}

// The band of years: yellow marks where the page is.
let current='',picked='',ticking=false;
function markYears(set){for(const b of $('years').children)b.disabled=set===null||(chosen<0&&!flat&&!set.has(b.dataset.year))}
function follow(){
 let now='';
 if(chosen>=0)now=albums[chosen][1];
 else if(year)now=year;
 else{
  const edge=$('bar').offsetHeight+innerHeight*.3;
  // In a row with several years the first counts, unless the band was used to go to another one.
  let row=null;
  for(const s of content.querySelectorAll('.period[data-year]')){
   const top=s.getBoundingClientRect().top;if(top>edge&&row!==null)break;
   if(top!==row||s.dataset.year===picked)now=s.dataset.year;
   row=top
  }
 }
 if(now===current)return;
 current=now;
 for(const b of $('years').children){
  const on=b.dataset.year===now;b.setAttribute('aria-current',String(on));
  if(on)$('years').scrollTo({left:b.offsetLeft-$('years').clientWidth/2+b.offsetWidth/2,behavior:'smooth'})
 }
}
addEventListener('scroll',()=>{if(!ticking){ticking=true;requestAnimationFrame(()=>{ticking=false;follow()})}},{passive:true});
function goToYear(y){
 if(chosen>=0||flat||type==='Dias')overview(0);
 if($('order').value==='name'){$('order').value='old';draw()}
 if(!content.querySelector('.period[data-year="'+y+'"]')){$('q').value='';type='';draw()}
 picked=y;content.querySelector('.period[data-year="'+y+'"]').scrollIntoView();follow()
}

function fillDetails(r){
 const scan=/coolscan/i.test(r[9]);
 const info=[['Kapitel',r[19]],['Zeitangabe',when(r)],['Schlagwörter',r[16].join(' · ')],['Technik',r[17]],['Dauer',r[7]?duration(r[7]):''],['Größe',size(r[8])],[scan?'Scanner':'Kamera',r[9]],[scan?'Scanzeit':'Gespeicherte Zeit',r[10]],['Dateipfad',r[3]],['Früher',r[4]!==r[3]?r[4]:'']];
 $('detail').innerHTML='<span class="fine">'+labels[r[0]][0]+' · '+html(owner.get(r)[2])+'</span><h2>'+html(r[1])+'</h2>'+(r[6]?'<p>'+html(r[6])+'</p>':'')+links(r[3])+'<dl>'+info.filter(([,v])=>v).map(([k,v])=>'<dt>'+k+'</dt><dd>'+html(v)+'</dd>').join('')+'</dl>'
  +(r[5]?'<details><summary>Unbearbeitete Aufnahme</summary>'+links(r[5])+'</details>':'')
  +(r[14]?'<details><summary>Weitere frühere Dateinamen</summary>'+r[14].map(name=>'<p class="fine">'+html(name)+'</p>').join('')+'</details>':'')
  +(r[13]?'<details><summary>Die passende Stelle in der Diaschau</summary><div class="files"><a class="button"'+newTab+' href="'+local(r[13][0])+'#t='+r[13][1]+'">Film ab '+duration(r[13][1])+'</a></div></details>':'');
 $('detail').scrollTop=0
}

let serial=0,awakeTimer=0,touch=null,playing=false,timer=0,saved=null;
const frames=new Map();
function schedule(){
 clearTimeout(timer);
 if(!playing)return;
 const next=shown.findIndex((r,n)=>n>idx&&r[0]==='Foto');
 if(next<0){setPlaying(false);return}
 timer=setTimeout(()=>{if(document.hidden){schedule();return}idx=next;view()},5000)
}
function setPlaying(on){
 playing=on;stage.classList.toggle('running',on);
 $('play').setAttribute('aria-pressed',String(on));$('play').textContent=on?'Pause':'Diashow';
 if(on)setClean(true);
 schedule()
}
function showInfo(on){
 $('detail').hidden=!on;$('info').setAttribute('aria-expanded',String(on));
 box.classList.toggle('has-info',on);
 if(on){setPlaying(false);setClean(false)}
}
function setClean(on){
 if(on)showInfo(false);
 $('expand').textContent=on?'Leiste zeigen':'Nur Foto';
 box.classList.toggle('clean',on);box.classList.remove('awake');
 clearTimeout(awakeTimer)
}
function wake(){
 if(!box.classList.contains('clean'))return;
 box.classList.add('awake');clearTimeout(awakeTimer);
 awakeTimer=setTimeout(()=>box.classList.remove('awake'),2200)
}
function loadPhoto(r){
 if(!frames.has(r)){
  const img=element(turned(local(r[3]),shape(r)[1]||0));img.alt=r[1];img.draggable=false;frames.set(r,img)
 }
 return frames.get(r)
}
function trimFrames(){
 const nearby=[shown[idx],shown[idx-1],shown[idx+1]];
 for(const k of frames.keys())if(!nearby.includes(k))frames.delete(k);
 return nearby
}
function preload(){for(const r of trimFrames())if(r?.[0]==='Foto'&&!frames.has(r))loadPhoto(r).decode().catch(()=>{})}
function errorNotice(r){
 $('notice').innerHTML='Der Browser kann diese Datei nicht anzeigen. <a'+newTab+' href="'+local(r[3])+'">Datei öffnen</a>';
 $('notice').hidden=false
}
function stopMedia(){for(const el of stage.querySelectorAll('video,audio'))el.pause()}
function controls(){
 for(const [button,panel,other] of [['how','help','instructions'],['transfer','instructions','help']])$(button).onclick=()=>{
  $(other).open=false;$(panel).open=!$(panel).open;if($(panel).open)$(panel).scrollIntoView({block:'nearest'})
 };
 $('q').oninput=()=>{clearTimeout(searchTimer);searchTimer=setTimeout(()=>{chosen=-1;flat=false;year='';if(type==='Dias')type='';draw();if($('bar').getBoundingClientRect().top<=0)toBar()},130)};
 $('order').onchange=()=>draw();
 $('kinds').onclick=e=>{
  const k=e.target.dataset.kind;if(k===undefined)return;
  if(k==='Dias'){enter(()=>{type=k;chosen=-1;flat=false;year=''});return}
  type=k;if(chosen>=0&&k&&k!=='weitere'&&albums[chosen][7].some(r=>r[0]===k)||chosen>=0&&!k){draw();return}
  chosen=-1;flat=false;year='';draw();if($('bar').getBoundingClientRect().top<=0)toBar()
 };
 $('up').onclick=()=>pageTo(0);
 $('years').onclick=e=>{const b=e.target.closest('button');if(b)goToYear(b.dataset.year)};
 $('years').addEventListener('wheel',e=>{if(!e.deltaX&&$('years').scrollWidth>$('years').clientWidth){e.preventDefault();$('years').scrollLeft+=e.deltaY}},{passive:false});
 document.addEventListener('click',e=>{
  const el=e.target.closest('[data-album],[data-file],[data-whole]');if(!el)return;
  if(el.dataset.file!==undefined)openAt(+el.dataset.file);
  else if(el.dataset.whole!==undefined)enter(()=>{year=el.dataset.whole;flat=true});
  else enter(()=>{if(el.id==='where'){type='';$('q').value=''}flat=false;year='';chosen=+el.dataset.album})
 });
 const lively=albums.map((a,i)=>i).filter(i=>look.covers[i]&&!look.covers[i][5]);
 $('surprise').hidden=!lively.length;
 $('surprise').onclick=()=>enter(()=>{type='';flat=false;year='';$('q').value='';chosen=lively[Math.floor(Math.random()*lively.length)]});
 const picks=lively.map(i=>albums[i][7].find(r=>r[3]===look.covers[i][4]&&r[0]==='Foto')).filter(Boolean).sort((x,y)=>coll.compare(sortDate(owner.get(x)),sortDate(owner.get(y))));
 $('tour').hidden=!picks.length;
 $('tour').onclick=()=>{
  saved={shown,idx};shown=picks;openAt(0);setPlaying(true)
 };
}
function reader(){
 $('play').onclick=()=>setPlaying(!playing);
 $('info').onclick=()=>showInfo($('detail').hidden);
 $('expand').onclick=()=>setClean(!box.classList.contains('clean'));
 box.addEventListener('pointermove',wake);
 stage.addEventListener('click',e=>{if(e.target.matches('#stage>img')){setPlaying(false);setClean(!box.classList.contains('clean'))}});
 stage.addEventListener('touchstart',e=>{touch=e.touches.length===1&&e.target.matches('#stage>img')?e.touches[0]:null},{passive:true});
 stage.addEventListener('touchend',e=>{
  if(!touch)return;
  const dx=e.changedTouches[0].clientX-touch.clientX,dy=e.changedTouches[0].clientY-touch.clientY;touch=null;
  if(Math.abs(dx)>55&&Math.abs(dx)>1.5*Math.abs(dy))$(dx<0?'next':'prev').click()
 },{passive:true});
 $('close').onclick=()=>box.close();
 $('next').onclick=()=>{if(idx<shown.length-1){idx++;view()}};
 $('prev').onclick=()=>{if(idx){idx--;view()}};
 document.addEventListener('keydown',e=>{
  if(!box.open||e.altKey||e.ctrlKey||e.metaKey)return;
  if(e.key==='Escape'&&!$('detail').hidden){e.preventDefault();showInfo(false);return}
  if(e.key==='Escape'&&box.classList.contains('clean')){e.preventDefault();setPlaying(false);setClean(false);return}
  if(e.target.matches('video,audio,select,input'))return;
  if(!e.repeat&&e.key.toLowerCase()==='i'){$('info').click();return}
  if(!e.repeat&&e.key.toLowerCase()==='f'&&!$('expand').hidden){$('expand').click();return}
  if(e.code==='Space'&&!$('play').hidden){e.preventDefault();if(!e.repeat)setPlaying(!playing);return}
  if(e.key==='ArrowLeft'||e.key==='ArrowRight'){e.preventDefault();$(e.key==='ArrowLeft'?'prev':'next').click()}
 });
 box.onclose=()=>{
  ++serial;const at=idx,mine=!saved;setPlaying(false);showInfo(false);setClean(false);
  if(saved){shown=saved.shown;idx=saved.idx;saved=null}
  stopMedia();stage.replaceChildren();$('detail').replaceChildren();$('notice').hidden=true;
  $('caption').textContent='';$('position').textContent='';frames.clear();
  if(mine){
   if(at>=limit){limit=at+60;draw(true)}
   const tile=content.querySelector('[data-file="'+at+'"]');tile?.scrollIntoView({block:'nearest'});tile?.focus({preventScroll:true})
  }
  if(history.state==='photo')history.back()
 }
}
function documentView(r){
 const panel=document.createElement('div');panel.className='sheet';
 const link='<a'+newTab+' href="'+local(r[3])+'">PDF öffnen</a>';
 if(data.pages&&r[18]){
  panel.innerHTML='<div class="readtools"><select id="page" aria-label="Seite wählen"></select><label><input id="contrast" type="checkbox" checked> Mehr Kontrast</label>'+link+'</div><p id="pageTitle"></p><img id="scan" alt="Handschrift">';
  const select=panel.querySelector('#page'),contrast=panel.querySelector('#contrast'),scan=panel.querySelector('#scan');
  data.pages.forEach((_,i)=>select.add(new Option('Seite '+(i+1)+' von '+data.pages.length,i)));
  const terms=norm($('q').value).split(' ').filter(Boolean);
  const match=data.pages.findIndex(([t])=>terms.some(w=>w.length>3&&norm(t).includes(w)));
  if(match>=0)select.value=String(match);
  const render=()=>{
   const [caption,b64,factor]=data.pages[+select.value];
   panel.querySelector('#pageTitle').textContent=caption;scan.src='data:image/webp;base64,'+b64;
   scan.style.filter=contrast.checked?'brightness('+(1+1/factor)/2+') contrast('+factor+')':'none'
  };
  select.onchange=render;contrast.onchange=render;render()
 }else{
  panel.classList.add('pdf');panel.innerHTML='<p>'+html(r[1])+' · '+link+'</p>';
  const pdf=document.createElement('iframe');pdf.title=r[1];pdf.src=local(r[3]);panel.append(pdf)
 }
 return panel
}
function view(){
 const ticket=++serial,r=shown[idx],a=owner.get(r),photo=r[0]==='Foto';
 const live=()=>ticket===serial&&box.open;
 clearTimeout(timer);clearTimeout(searchTimer);trimFrames();stopMedia();
 if(!photo){setPlaying(false);setClean(false)}
 $('play').hidden=!photo||!shown.some((v,j)=>j>idx&&v[0]==='Foto');$('expand').hidden=!photo;
 $('prev').disabled=idx===0;$('next').disabled=idx===shown.length-1;
 const commit=(el,failed=false)=>{
  if(!live())return;
  const old=stage.querySelector(':scope>img:not(.leaving)');
  // In a slideshow the photos fade into each other.
  if(playing&&old&&old!==el&&!matchMedia('(prefers-reduced-motion:reduce)').matches){
   for(const x of [...stage.children])if(x!==old)x.remove();
   old.classList.add('leaving');stage.append(el);
   el.animate([{opacity:0},{opacity:1}],{duration:900,easing:'ease'});
   old.animate([{opacity:1},{opacity:0}],{duration:900,easing:'ease'}).finished.then(()=>{old.classList.remove('leaving');if(old.parentNode===stage&&stage.lastElementChild!==old)old.remove()},()=>{})
  }else stage.replaceChildren(el);
  $('notice').hidden=true;if(failed)errorNotice(r);
  $('position').textContent=human(idx+1)+' von '+human(shown.length);
  $('track').style.setProperty('--at',(idx+1)/shown.length);
  $('caption').textContent=[r[1]!==a[2]?r[1]:'',a[2],r[19],when(r)].filter((x,i,all)=>x&&all.indexOf(x)===i).join(' · ');
  fillDetails(r);preload();schedule()
 };
 if(photo){
  const img=loadPhoto(r);
  img.decode().then(()=>{if(live())requestAnimationFrame(()=>commit(img))},()=>{
   if(!live())return;
   commit(element(preview(r)||'<span></span>'),true)
  })
 }else if(r[0]==='Dokument'){
  requestAnimationFrame(()=>{if(live())commit(documentView(r))})
 }else{
  const film=r[0]==='Film',v=document.createElement(film?'video':'audio');
  v.controls=true;v.preload='metadata';v.playsInline=true;
  let panel=v;
  if(film){if(still(r))v.poster=still(r)}
  else{panel=document.createElement('div');panel.className='sheet';panel.innerHTML='<div class="listen">'+preview(r)+'<h2>'+html(r[1])+'</h2></div>';panel.firstChild.append(v)}
  v.onerror=()=>{if(live())errorNotice(r)};
  v.src=local(r[3]);requestAnimationFrame(()=>commit(panel,!!v.error))
 }
}
init()
