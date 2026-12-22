const fs=require('fs');const F=fs.readFileSync(process.argv[2],'utf8');const src=F.split(/data-dc-script[^>]*>/)[1].split('</script>')[0];
class DCLogic{constructor(p){this.props=p}setState(f){const n=typeof f==='function'?f(this.state):f;if(n)this.state={...this.state,...n}}}
global.cancelAnimationFrame=()=>{};global.requestAnimationFrame=()=>0;
const C=new Function('DCLogic',src+';return Component')(DCLogic);const W=ms=>new Promise(r=>setTimeout(r,ms));
const ev=(x=0,y=0)=>({clientX:x,clientY:y,pointerId:1,currentTarget:{},stopPropagation(){}});
const show=(c,l)=>{const v=c.renderVals();console.log(l.padEnd(30),JSON.stringify(c.state.clips.map(x=>['#'+x.id,+x.a.toFixed(2),+x.b.toFixed(2),'@'+x.at.toFixed(2)])),'|',v.saveTitle,v.saveSub,'| made',c.state.made.map(m=>m.tag).join())};
(async()=>{const c=new C({});const V=()=>c.renderVals();show(c,'open');
V().saveDown(ev(0,500));V().saveMove(ev(0,440));V().saveUp();await W(6300);show(c,'compress: press, slide');
V().shutDown(ev());V().shutUp(ev());show(c,'photo: 1 tap');
c.setState({t:1});V().shutDown(ev());await W(260);c.setState({t:2});V().shutUp(ev());show(c,'hold, release');
c.setState({t:3});V().shutDown(ev());await W(260);V().shutMove(ev(0,-60));V().shutUp(ev());console.log('  locked',c.state.rec);V().stripDown(ev(200));V().laneMove(ev(100));V().laneUp();V().shutDown(ev());V().shutUp(ev());show(c,'hold, lock, scrub, tap');
V().blocks.find(b=>b.label=='#2').down(ev(300));V().reelDown(ev(300));await W(300);V().laneMove(ev(120));V().laneUp();show(c,'hold-drag #2 first');
c.dragged=false;c.setState({sel:null});V().marks.find(m=>m.label=='#2').pick();V().grips[1].down(ev());V().grips[1].move(ev(-20));V().grips[1].up();show(c,'trim picked');
V().saveDown(ev(0,500));V().saveMove(ev(0,430));V().saveUp();await W(6300);show(c,'slide a little: original');
V().saveDown(ev(0,500));V().saveMove(ev(0,215));V().saveUp();await W(300);V().saveDown(ev());V().saveUp();show(c,'far, then tap: cancelled');await W(200);console.log('  job',JSON.stringify(c.state.job),c.state.saving,c.state.note);
V().choices[4].flip();console.log('  5th refused:',c.state.on.length,c.state.note);V().choices[0].flip();V().choices[4].flip();console.log('  swapped:',V().ways.map(w=>w.name+' '+w.size).join(', '));
c.dragged=false;V().remove();show(c,'remove');V().undo();show(c,'undo');
c.setState({sel:null});V().toggleLayers();V().blocks[0].down(ev(300,0));V().reelDown(ev(300,0));await W(300);V().laneMove(ev(350,50));V().laneUp();show(c,'layers: overlay');
const f=new C({screen:'failed'});let v=f.renderVals();console.log('failed:',v.steps.map(q=>q.name+' '+q.right),v.jobFailed,v.saveTitle);v.retry();await W(3300);console.log('retried:',f.renderVals().steps.map(q=>q.right),f.state.made.map(m=>m.tag));const g=new C({screen:'stages'});g.step(1);g.cancel();console.log('cancel in 2:',g.state.note,g.state.made.map(m=>m.tag));const holes=[...F.matchAll(/\{\{ (\w+)[ .]/g)].map(m=>m[1]);const loops=[...F.matchAll(/ as="(\w)"/g)].map(m=>m[1]);console.log('missing',[...new Set(holes)].filter(h=>!(h in V())&&!loops.includes(h)));process.exit()})();
