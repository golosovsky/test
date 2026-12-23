// The prototype's flows by finger, and its colours. node check.js [folder for pictures]
const {chromium}=require('playwright'),assert=require('assert'),path=require('path');(async()=>{
const b=await chromium.launch(),p=await b.newPage({viewport:{width:411,height:860},deviceScaleFactor:1}),errs=[],out=process.argv[2]
p.on('pageerror',e=>errs.push(e.message));await p.goto('file://'+path.resolve(__dirname,'index.html'),{waitUntil:'load'})
const st=()=>p.evaluate(()=>proto.state()),shot=n=>out&&p.screenshot({path:path.join(out,n+'.png')}),click=s=>p.click(s)
const hold=async ms=>{const r=await p.locator('#sh').boundingBox();await p.mouse.move(r.x+40,r.y+40);await p.mouse.down();await p.waitForTimeout(250+ms);await p.mouse.up()}
await shot('1-start')
// a new project of one video, unnamed: two touches and the picker's
await click('[data-do=new]');await click('[data-pick="0"]');await shot('2-picker');await click('[data-do=picked]')
let s=await st();assert.equal(s.P.n,'23 Dec 2026, 14:05');assert(!await p.isVisible('#files'));await shot('3-one-video')
await hold(700);s=await st();assert.equal(s.P.c.length,1);assert(!await p.isVisible('#files'))
// add two more: the row unfolds, on the first new one
await click('#add');await click('[data-pick="1"]');await click('[data-pick="2"]');await click('[data-do=added]')
s=await st();assert.deepEqual([s.P.v.length,s.cur],[3,1]);assert(await p.isVisible('#files'));assert(!await p.isVisible('#add'))
await hold(700);s=await st();assert.deepEqual(s.P.c.map(c=>c.f),[0,1])
await click('.file[data-f="0"]');s=await st();assert.equal(s.cur,0);assert(s.at[0]>.6,'a video keeps its place')
await click('.file[data-f="0"]');assert.equal((await st()).sheet,'info');await shot('6-details')
await click('[data-do=drop]');s=await st();assert.deepEqual([s.P.v.length,s.P.c.length],[2,1]);await click('#undo');s=await st();assert.deepEqual([s.P.v.length,s.P.c.length],[3,2])
// the row follows the result across a cut
await p.evaluate(()=>proto.go('many'));await shot('4-three-videos')
const r=await p.locator('#res').boundingBox();const drag=async dx=>{const x=dx<0?355:200;await p.mouse.move(x,r.y+20);await p.mouse.down();await p.mouse.move(x+dx,r.y+20,{steps:5});await p.mouse.up()}
await drag(200);s=await st();assert.deepEqual([s.on,s.cur],[true,0]);await drag(-420);s=await st();assert.equal(s.cur,2,'at '+s.rt);await shot('5-result-follows')
await click('#name');await p.fill('#rename','Hotel');await shot('7-project');assert.equal((await st()).P.n,'Hotel')
await p.evaluate(()=>proto.go('many'));await p.evaluate(()=>{const s=proto.state();s.P.c.length=0});await click('.file[data-f="0"]');await shot('8-nothing-cut')
// colours: 8 videos, 300 clips each, plain, picked (lighter) and dimmed: always nearest to their own video's hue
const bad=await p.evaluate(()=>{const lin=c=>(c/=255)<=.04045?c/12.92:((c+.055)/1.055)**2.4,hue=c=>{const[r,g,b]=c.map(lin),l=Math.cbrt(.4122214708*r+.5363325363*g+.0514459945*b),m=Math.cbrt(.2119034982*r+.6806995451*g+.1073969566*b),s=Math.cbrt(.0883024619*r+.2817188376*g+.6299787005*b);return(Math.atan2(.0259040371*l+.7827717662*m-.808675766*s,1.9779984951*l-2.428592205*m+.4505937099*s)*180/Math.PI+360)%360}
 let n=0;for(let f=0;f<8;f++)for(let k=0;k<300;k++){const c=proto.tint(f,proto.shade(k)).match(/\d+/g).map(Number);for(const v of[c,c.map(x=>x+(255-x)*.2),c.map(x=>x*.38)]){const d=proto.HUES.map(h=>Math.abs((hue(v)-h+540)%360-180));if(d.indexOf(Math.min(...d))!=f)n++}}return n})
assert.equal(bad,0,bad+' tints nearer to another video');assert.deepEqual(errs,[]);await b.close();console.log('all flows fine, 7200 tints each nearest to their own video')})().catch(e=>{console.error(e);process.exit(1)})
