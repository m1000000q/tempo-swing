// Vuelo de la bola: arrastre + sustentación (Magnus), integrado en 3D. x lateral (+derecha), y adelante, z arriba.
const M=0.04593,R=0.02134,A=Math.PI*R*R,RHO=1.2,G=9.81;
function fly(o,P){
  P=P||{};const cd0=P.cd0??0.2,cd1=P.cd1??0.3,cl0=P.cl0??0.08,cl1=P.cl1??0.8,tau=P.tau??25;
  const v0=o.ball,la=o.launch*Math.PI/180,dir=o.dir*Math.PI/180,ax=o.axis*Math.PI/180;
  let v=[v0*Math.cos(la)*Math.sin(dir),v0*Math.cos(la)*Math.cos(dir),v0*Math.sin(la)],p=[0,0,0];
  // eje de giro: backspin = eje horizontal perpendicular a la salida, inclinado 'axis' (+ curva a la derecha)
  const h=[Math.cos(dir),-Math.sin(dir),0];          // backspin: ω apunta a la izquierda del vuelo… (con ω×v hacia arriba)
  let w0=o.spin*2*Math.PI/60;const pts=[[0,0,0,0]];let t=0,dt=1/400,apex=0;
  for(let i=0;i<40000;i++){
    const sp=Math.hypot(...v),w=w0*Math.exp(-t/tau),S=R*w/sp;
    const cd=cd0+cd1*S,cl=Math.min(0.35,cl0+cl1*S);
    // eje de giro unitario: horizontal (izquierda del vuelo) inclinado hacia arriba por 'axis'
    const fx=v[0]/sp,fy=v[1]/sp;const hl=[fy,-fx,0],hn=Math.hypot(hl[0],hl[1])||1;
    const wa=[hl[0]/hn*Math.cos(ax),hl[1]/hn*Math.cos(ax),-Math.sin(ax)];   // axis>0: inclina → curva derecha
    // ω × v
    const c=[wa[1]*v[2]-wa[2]*v[1],wa[2]*v[0]-wa[0]*v[2],wa[0]*v[1]-wa[1]*v[0]],cn=Math.hypot(...c)||1;
    const k=0.5*RHO*A*sp*sp/M;
    const a=[-k*cd*v[0]/sp+k*cl*c[0]/cn,-k*cd*v[1]/sp+k*cl*c[1]/cn,-k*cd*v[2]/sp+k*cl*c[2]/cn-G];
    v=[v[0]+a[0]*dt,v[1]+a[1]*dt,v[2]+a[2]*dt];p=[p[0]+v[0]*dt,p[1]+v[1]*dt,p[2]+v[2]*dt];t+=dt;
    apex=Math.max(apex,p[2]);if(i%8===0)pts.push([p[0],p[1],p[2],t]);
    if(p[2]<0&&v[2]<0)break;
  }
  pts.push([p[0],p[1],0,t]);
  const carry=[p[0],p[1]],land=Math.atan2(-v[2],Math.hypot(v[0],v[1]))*180/Math.PI;
  // pique y rodada: pierde según ángulo de bajada y spin
  let hs=Math.hypot(v[0],v[1]),u=[v[0]/hs,v[1]/hs];const wl=w0*Math.exp(-t/tau)*60/2/Math.PI;
  // pique y rodada (empírico): más rodada con bajada plana y poco spin
  const f=Math.max(0,1-land/62)**1.6,sp=Math.max(0.15,1-wl/9000);
  let roll=Math.max(0.3,hs*4*f*sp);
  const tr=[];let q=[p[0],p[1],0],tt=t,rv=Math.sqrt(2*2*roll);   // frena a 2 m/s²
  while(rv>0.05){q=[q[0]+u[0]*rv/30,q[1]+u[1]*rv/30,0];rv-=2/30;tt+=1/30;tr.push([q[0],q[1],0,tt])}
  q=[p[0]+u[0]*roll,p[1]+u[1]*roll,0];if(tr.length)tr[tr.length-1]=[q[0],q[1],0,tt];
  return {pts,roll:tr,carry,total:[q[0],q[1]],apex,land,t,hang:t};
}
module.exports={fly};
if(require.main===module){
  const P={};
  const cases=[['Driver tour',74.7,10.9,2686,251,'275yd'],['7i tour',53.6,16.3,7097,157,'172'],['PW tour',45.6,24.2,9304,124,'136'],['Driver amateur(14hcp)',58,13.2,3275,189,'~207yd'],['7i amateur',45.6,19,6900,122,'~133yd']];
  for(const [n,b,l,s,ref] of cases){const r=fly({ball:b,launch:l,spin:s,dir:0,axis:0},P);console.log(n.padEnd(22),'carry',r.carry[1].toFixed(0),'ref',ref,'apex',r.apex.toFixed(1),'land',r.land.toFixed(0),'total',r.total[1].toFixed(0))}
  const r=fly({ball:70,launch:12,spin:2800,dir:2,axis:10});console.log('fade',r.carry.map(x=>x.toFixed(1)))
}
