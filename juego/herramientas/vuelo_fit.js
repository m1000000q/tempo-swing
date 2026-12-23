const {fly}=require('./vuelo_ajuste.js');
const C=[[74.7,10.9,2686,251,29],[53.6,16.3,7097,157,29],[45.6,24.2,9304,124,27],[58,13.2,3275,189,null],[44.7,17.7,6470,131,null]];
let best=[1e9];
for(const cd0 of [0.16,0.18,0.2,0.22])for(const cd1 of [0.1,0.2,0.3,0.45])for(const cl0 of [0.04,0.08,0.12])for(const cl1 of [0.4,0.6,0.8,1.0])for(const cap of [0.25,0.3]){
  let e=0;const P={cd0,cd1,cl0,cl1};
  for(const [b,l,s,ref,ap] of C){const r=fly({ball:b,launch:l,spin:s,dir:0,axis:0},P);e+=((r.carry[1]-ref)/ref)**2;if(ap)e+=0.3*((r.apex-ap)/ap)**2}
  if(e<best[0])best=[e,P];
}
console.log(best);const P=best[1];
for(const [b,l,s,ref,ap] of C){const r=fly({ball:b,launch:l,spin:s,dir:0,axis:0},P);console.log(r.carry[1].toFixed(0),ref,r.apex.toFixed(1),ap,r.land.toFixed(0),r.total[1].toFixed(0))}
