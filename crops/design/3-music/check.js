// The prototype's logic through the music flows: node check.js
const fs=require('fs');const F=fs.readFileSync(__dirname+'/project/Main.dc.html','utf8');const src=F.split(/data-dc-script[^>]*>/)[1].split('</script>')[0];const assert=require('assert');
class DCLogic{constructor(p){this.props=p}setState(f){const n=typeof f==='function'?f(this.state):f;if(n)this.state={...this.state,...n}}}
global.cancelAnimationFrame=()=>{};global.requestAnimationFrame=()=>0;
const C=new Function('DCLogic',src+';return Component')(DCLogic);const W=ms=>new Promise(r=>setTimeout(r,ms));
const ev=(x=0,y=0)=>({clientX:x,clientY:y,pointerId:1,currentTarget:{},stopPropagation(){}});
(async()=>{
  for(const s of ['reel','stack','add','phone','youtube','getting','music','song','folded','whole','start','layers','save','failed'])new C({screen:s}).renderVals();
  const c=new C({screen:'reel'}),V=()=>c.renderVals();
  assert(!V().musicLane);V().toggleLayers();assert(V().canAdd);
  V().addDown(ev(0,500));V().addMove(ev(0,460));V().addUp();assert(V().isFiles);V().files[0].go();assert.equal(c.state.music.name,'Night Drive');
  assert.equal(V().saveSub,'2 clips · 2.3 s'); // the song never makes the result longer
  V().reelDown(ev(300));V().song.down(ev(300));await W(300);V().laneMove(ev(188));V().laneUp();assert(Math.abs(c.state.music.at+1)<.01); // left past the start: the intro is skipped
  c.dragged=false;V().songGrips[1].down(ev(300));V().songGrips[1].move(ev(244));V().songGrips[1].up();assert(Math.abs(c.span(c.state).b-1.8)<.01);
  V().song.ear();assert(c.state.music.mute);V().undo();assert(!c.state.music.mute);
  c.setState({sel:'m'});V().remove();assert(!c.state.music);V().undo();assert(c.state.music);V().toggleLayers();assert(V().musicLane&&!V().open);
  const y=new C({screen:'stack'}),Y=()=>y.renderVals();Y().addDown(ev(0,500));Y().addMove(ev(0,400));Y().addUp();assert(Y().isLink);Y().getLink();assert(y.state.wrong);
  Y().typeLink({target:{value:'https://youtu.be/xxxxxxxxxxx'}});Y().getLink();assert(Y().getting);await W(3500);assert(y.state.music);
  const w=new C({screen:'whole'}).renderVals();assert.equal(w.saveTitle,'Save');
  const holes=[...F.matchAll(/\{\{ (\w+)[ .]/g)].map(m=>m[1]),loops=[...F.matchAll(/ as="(\w)"/g)].map(m=>m[1]);const gone=[...new Set(holes)].filter(h=>!(h in V())&&!loops.includes(h)&&!['true','false'].includes(h));assert.deepEqual(gone,[]);
  console.log('all fine');process.exit()})();
