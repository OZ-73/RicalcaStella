/* Aggancio al foglio: riconosce i quattro riferimenti stampati su un A4 (210x297 mm).
   Usa le variabili definite in index.html. */

/* Proiezioni: matrici 3x3 scritte per righe */
const mul=(a,b)=>[0,1,2,3,4,5,6,7,8].map(i=>{const r=i/3|0,c=i%3;return a[r*3]*b[c]+a[r*3+1]*b[c+3]+a[r*3+2]*b[c+6]});
const project=(m,x,y)=>{const w=m[6]*x+m[7]*y+m[8];return{x:(m[0]*x+m[1]*y+m[2])/w,y:(m[3]*x+m[4]*y+m[5])/w}};
function invert(m){const[a,b,c,d,e,f,g,h,i]=m;return[e*i-f*h,c*h-b*i,b*f-c*e,f*g-d*i,a*i-c*g,c*d-a*f,d*h-e*g,b*g-a*h,a*e-b*d]}

/* Minimi quadrati: trova la proiezione foglio (mm) -> schermo (pixel) */
function homography(src,dst){
  const A=Array.from({length:8},()=>new Array(9).fill(0));
  src.forEach(([sx,sy],i)=>{
    const x=sx/100,y=sy/100,u=dst[i].x/500,v=dst[i].y/500;
    for(const[row,val]of[[[x,y,1,0,0,0,-u*x,-u*y],u],[[0,0,0,x,y,1,-v*x,-v*y],v]])
      for(let r=0;r<8;r++){for(let c=0;c<8;c++)A[r][c]+=row[r]*row[c];A[r][8]+=row[r]*val}
  });
  for(let c=0;c<8;c++){
    let p=c;for(let r=c+1;r<8;r++)if(Math.abs(A[r][c])>Math.abs(A[p][c]))p=r;
    [A[c],A[p]]=[A[p],A[c]];
    if(Math.abs(A[c][c])<1e-12)return null;
    for(let r=0;r<8;r++){if(r===c)continue;const f=A[r][c]/A[c][c];for(let k=c;k<9;k++)A[r][k]-=f*A[c][k]}
  }
  const h=A.map((r,i)=>r[8]/r[i]);
  return[h[0]*5,h[1]*5,h[2]*500, h[3]*5,h[4]*5,h[5]*500, h[6]/100,h[7]/100,1];
}

/* Posizione dei quadrati (mm dall'angolo in alto a sinistra), uguale a quella dei fogli stampati.
   0-3: primo foglio, quattro quadrati da 30 mm. 4-13: foglio attuale, dieci quadrati da 20 mm. */
const MARKS=[
  ...[[10,10],[170,10],[170,257],[10,257]].map(p=>[...p,30]),
  ...[10,95.67,181.33,267].flatMap(y=>[[10,y,20],[180,y,20]]),
  [95,10,20],[95,267,20]
].map(([left,top,side])=>{
  // la misura comprende un bordo bianco: il quadrato nero è rientrato di un decimo per lato
  const x=left+side/10-105,y=top+side/10-148.5;
  side*=.8;
  return[[x,y],[x+side,y],[x+side,y+side],[x,y+side]];
});
const REF=[[-95,-138.5],[95,-138.5],[95,138.5],[-95,138.5]];
const grab=document.createElement('canvas'),gctx=grab.getContext('2d',{willReadFrequently:true});
let detector=null,smooth=null,lastSeen=0,timer=null;

function track(){
  if(!anchored)return;
  const vw=cam.videoWidth,vh=cam.videoHeight;
  if(vw&&document.visibilityState==='visible'){
    const k=Math.min(1,960/Math.max(vw,vh)),w=Math.round(vw*k),h=Math.round(vh*k);
    if(grab.width!==w||grab.height!==h){grab.width=w;grab.height=h}
    gctx.drawImage(cam,0,0,w,h);
    const found=detector.detect(gctx.getImageData(0,0,w,h)).filter(m=>m.id<MARKS.length);
    // se si vede il foglio nuovo, ignora eventuali riconoscimenti del vecchio
    const recent=found.some(m=>m.id>=4);
    // dal fotogramma allo schermo, secondo come il video viene mostrato
    const whole=stage.classList.contains('whole'),W=stage.clientWidth,Hs=stage.clientHeight;
    const z=(whole?Math.min:Math.max)(W/vw,Hs/vh),ox=(W-vw*z)/2,oy=whole?0:(Hs-vh*z)/2;
    const src=[],dst=[],seen=new Set();
    for(const m of found){
      if(seen.has(m.id)||(recent&&m.id<4))continue;
      seen.add(m.id);
      m.corners.forEach((c,i)=>{src.push(MARKS[m.id][i]);dst.push({x:ox+c.x/k*z,y:oy+c.y/k*z})});
    }
    const raw=src.length&&homography(src,dst);
    if(raw){
      const now=REF.map(([x,y])=>project(raw,x,y));
      // smorza il tremolio ma segue subito i movimenti ampi
      if(smooth&&performance.now()-lastSeen<600){
        const move=Math.max(...now.map((p,i)=>Math.hypot(p.x-smooth[i].x,p.y-smooth[i].y)));
        const a=Math.min(1,Math.max(.25,move/25));
        smooth=now.map((p,i)=>({x:smooth[i].x+(p.x-smooth[i].x)*a,y:smooth[i].y+(p.y-smooth[i].y)*a}));
      }else smooth=now;
      lastSeen=performance.now();
      H=homography(REF,smooth);apply();
      $('status').textContent=`⚓ Foglio agganciato (${seen.size} quadrati)`;
    }else if(performance.now()-lastSeen>500)$('status').textContent='🔎 Cerco i riferimenti del foglio…';
  }
  timer=setTimeout(track,30);
}

$('anchor').onclick=()=>{
  if(!detector)detector=new AR.Detector({dictionaryName:'ARUCO_MIP_36h12',maxHammingDistance:5});
  anchored=!anchored;clearTimeout(timer);pts.clear();
  t=anchored?sheet:free;H=smooth=null;lastSeen=0;
  $('anchor').classList.toggle('on',anchored);$('status').hidden=!anchored;
  $('status').textContent='🔎 Cerco i riferimenti del foglio…';
  apply();
  if(anchored)track();
};
$('view').onclick=()=>{$('view').classList.toggle('on',stage.classList.toggle('whole'));smooth=null};
