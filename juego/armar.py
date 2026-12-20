import json,math,sys
import os
SRC=os.path.join(os.path.dirname(__file__),'..','wear','app','src','main','assets','courses')+'/'
OUT=os.path.join(os.path.dirname(__file__),'courses.json')
TPL=os.path.join(os.path.dirname(__file__),'plantilla.html')
def ll2m(lat0,lon0):
    ky=111320.0;kx=111320.0*math.cos(math.radians(lat0))
    return lambda p:((p['lon']-lon0)*kx,(p['lat']-lat0)*ky)
def inside(pt,poly):
    x,y=pt;c=False;n=len(poly)
    for i in range(n):
        x1,y1=poly[i];x2,y2=poly[(i+1)%n]
        if (y1>y)!=(y2>y) and x<(x2-x1)*(y-y1)/(y2-y1)+x1:c=not c
    return c
def centroid(poly):
    return (sum(p[0] for p in poly)/len(poly),sum(p[1] for p in poly)/len(poly))
def simplify(poly,tol=0.25):
    out=[poly[0]]
    for p in poly[1:]:
        if math.dist(p,out[-1])>=tol:out.append(p)
    if len(out)>3 and math.dist(out[0],out[-1])<tol:out.pop()
    return out
out=[]
for f,name in [('cng.json','Centro Nacional de Golf'),('barberan.json','Barberán y Collar')]:
    els=json.load(open(SRC+f))['elements']
    holes=[e for e in els if e.get('tags',{}).get('golf')=='hole']
    holes.sort(key=lambda e:int(e['tags']['ref']))
    res=[]
    for h in holes:
        g=h['geometry'];pin=g[-1];prev=g[-2]
        tom=ll2m(pin['lat'],pin['lon'])
        greens=[[tom(p) for p in e['geometry']] for e in els if e.get('tags',{}).get('golf')=='green']
        gr=[p for p in greens if inside((0,0),p)]
        if not gr:
            gr=sorted(greens,key=lambda p:math.dist((0,0),centroid(p)))
            if math.dist((0,0),centroid(gr[0]))>40:print('skip',f,h['tags']);continue
        green=gr[0]
        px,py=(0,0) if inside((0,0),green) else centroid(green)
        sh=lambda poly:[[round(x-px,2),round(y-py,2)] for x,y in simplify(poly)]
        a=tom(prev);ax,ay=a[0]-px,a[1]-py;n=math.hypot(ax,ay)
        feats=[]
        for e in els:
            t=e.get('tags',{});k=t.get('golf') or t.get('natural')
            kind='bunker' if k=='bunker' else 'water' if k in('water','water_hazard','lateral_water_hazard') else None
            if not kind:continue
            poly=[tom(p) for p in e['geometry']]
            if min(math.dist((x-px,y-py),(0,0)) for x,y in poly)<45:feats.append([kind,sh(poly)])
        res.append({'n':int(h['tags']['ref']),'par':int(h['tags'].get('par') or 0),'green':sh(green),'from':[round(ax/n,3),round(ay/n,3)],'f':feats})
    out.append({'name':name,'holes':res})
    print(name,len(res),'holes',[len(h['green']) for h in res])
# campos de EE. UU. con caídas reales: los arma lidar.py (cursos_eeuu.json + dem/)
us=os.path.join(os.path.dirname(__file__),'cursos_eeuu.json')
if os.path.exists(us):out+=json.load(open(us))
c=json.dumps(out,separators=(',',':'))
open(os.path.join(os.path.dirname(__file__),'index.html'),'w').write(open(TPL).read().replace('/*COURSES*/',c))
