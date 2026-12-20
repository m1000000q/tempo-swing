import json,math,re,io,sys,time,base64,urllib.request
import numpy as np,tifffile
from prep_util import inside,centroid,simplify   # reusa utilidades
STRAITS=['outward bound','cross country',"o' man",'glory','snake',"gremlin's ear",'shipwreck','on the rocks','down and dirty','voyageur','sand box','pop up','cliff hanger',"widow's watch",'grand strand','endless bite','pinched nerve','dyed in the wool']
SITES=[('pebble','Pebble Beach Golf Links',lambda h,cn:cn=='Pebble Beach Golf Course'),
 ('bethpage','Bethpage Black',lambda h,cn:h['tags'].get('ref','').startswith('Black - ')),
 ('pinehurst','Pinehurst No. 2',lambda h,cn:cn=='Pinehurst No. 2'),
 ('torrey','Torrey Pines South',lambda h,cn:cn=='Torrey Pines South Course'),
 ('sawgrass','TPC Sawgrass Stadium',lambda h,cn:h['tags'].get('name','').startswith('Stadium')),
 ('chambers','Chambers Bay',lambda h,cn:True),
 ('straits','Whistling Straits',lambda h,cn:h['tags'].get('name','').strip().lower() in STRAITS),
 ('harding','TPC Harding Park',lambda h,cn:not h['tags'].get('name','').startswith('Fleming'))]
def ll2m(lat0,lon0):
    ky=111320.0;kx=111320.0*math.cos(math.radians(lat0))
    return (lambda p:((p['lon']-lon0)*kx,(p['lat']-lat0)*ky)),(lambda x,y:(lat0+y/ky,lon0+x/kx))
def merc(la,lo):return lo*20037508.34/180, math.log(math.tan((90+la)*math.pi/360))*20037508.34/math.pi
def refnum(h):
    m=re.findall(r'\d+',h['tags'].get('ref',''))
    if h['tags'].get('ref','').startswith('Black - '):m=re.findall(r'\d+',h['tags']['ref'])
    return int(m[0]) if m else None
def gauss(a,s):
    r=int(3*s);k=np.exp(-np.arange(-r,r+1)**2/(2*s*s));k/=k.sum()
    p=np.pad(a,r,mode='edge')
    p=np.apply_along_axis(lambda v:np.convolve(v,k,'valid'),0,p)
    return np.apply_along_axis(lambda v:np.convolve(v,k,'valid'),1,p)
def dem_patch(tom_inv,x0,y0,x1,y1,res=0.5):
    corners=[tom_inv(x,y) for x in (x0,x1) for y in (y0,y1)]
    ms=[merc(*c) for c in corners];X0=min(m[0] for m in ms);X1=max(m[0] for m in ms);Y0=min(m[1] for m in ms);Y1=max(m[1] for m in ms)
    W=int(math.ceil((x1-x0)/res));H=int(math.ceil((y1-y0)/res))
    url=('https://elevation.nationalmap.gov/arcgis/rest/services/3DEPElevation/ImageServer/exportImage?'
         f'bbox={X0},{Y0},{X1},{Y1}&bboxSR=3857&imageSR=3857&size={W},{H}&format=tiff&pixelType=F32&interpolation=RSP_BilinearInterpolation&f=image')
    for t in range(4):
        try:
            b=urllib.request.urlopen(urllib.request.Request(url,headers={'User-Agent':'putt-game/0.1'}),timeout=120).read()
            a=tifffile.imread(io.BytesIO(b)).astype(float);break
        except Exception as e:
            print('retry',e);time.sleep(5*(t+1))
    else:raise SystemExit('dem failed')
    a=gauss(a,3.0)   # sigma 1.5 m: quita el ruido del láser, deja las caídas
    def sample(x,y):
        la,lo=tom_inv(x,y);X,Y=merc(la,lo)
        c=(X-X0)/(X1-X0)*W-0.5;r=(Y1-Y)/(Y1-Y0)*H-0.5
        c=min(max(c,0),W-1.001);r=min(max(r,0),H-1.001);i=int(c);j=int(r);u=c-i;v=r-j
        return a[j,i]*(1-u)*(1-v)+a[j,i+1]*u*(1-v)+a[j+1,i]*(1-u)*v+a[j+1,i+1]*u*v
    return sample,float(a.max()-a.min())
out=[]
only=sys.argv[1:] or [s[0] for s in SITES]
for sid,name,pick in SITES:
    if sid not in only:continue
    els=json.load(open(f'osm/{sid}.json'))['elements']
    courses=[e for e in els if e['tags'].get('leisure')=='golf_course']
    holes={}
    for h in [e for e in els if e['tags'].get('golf')=='hole' and len(e['geometry'])>=2]:
        tee=h['geometry'][0];cn=None
        for c in courses:
            for rg in c['rings']:
                if len(rg)>2 and inside((tee['lon'],tee['lat']),[(p['lon'],p['lat']) for p in rg]):cn=c['tags'].get('name')
        n=refnum(h)
        if n and 1<=n<=18 and pick(h,cn) and n not in holes:holes[n]=h
    res=[];demout={}
    for n in sorted(holes):
        h=holes[n];g=h['geometry'];pin=g[-1];prev=g[-2]
        tom,inv=ll2m(pin['lat'],pin['lon'])
        greens=[[tom(p) for p in e['geometry']] for e in els if e['tags'].get('golf')=='green' and len(e['geometry'])>3]
        gr=[p for p in greens if inside((0,0),p)]
        if not gr:
            gr=sorted(greens,key=lambda p:math.dist((0,0),centroid(p)))
            if not gr or math.dist((0,0),centroid(gr[0]))>40:print('skip',sid,n);continue
        green=gr[0];px,py=(0,0) if inside((0,0),green) else centroid(green)
        tom2,inv2=ll2m(*inv(px,py))
        sh=lambda poly:[[round(x-px,2),round(y-py,2)] for x,y in simplify(poly)]
        a=tom(prev);ax,ay=a[0]-px,a[1]-py;nn=math.hypot(ax,ay) or 1
        feats=[]
        for e in els:
            t=e['tags'];k=t.get('golf') or t.get('natural')
            kind='bunker' if k=='bunker' else 'water' if k in('water','water_hazard','lateral_water_hazard') else None
            if not kind or len(e.get('geometry',[]))<3:continue
            poly=[tom(p) for p in e['geometry']]
            if min(math.dist((x-px,y-py),(0,0)) for x,y in poly)<45:feats.append([kind,sh(poly)])
        G=sh(green);xs=[p[0] for p in G];ys=[p[1] for p in G]
        M=20;x0=math.floor(min(xs)-M);y0=math.floor(min(ys)-M);x1=math.ceil(max(xs)+M);y1=math.ceil(max(ys)+M)
        sample,rng=dem_patch(inv2,x0-2,y0-2,x1+2,y1+2)
        nx=x1-x0+1;ny=y1-y0+1;h0=sample(0,0)
        grid=np.array([[sample(x0+i,y0+j)-h0 for i in range(nx)] for j in range(ny)])
        mm=np.clip(np.round(grid*1000),-32000,32000).astype('<i2')
        demout[n]={'x0':x0,'y0':y0,'nx':nx,'ny':ny,'h':base64.b64encode(mm.tobytes()).decode()}
        # pendiente media del green (para controlar)
        gy,gx=np.gradient(grid);ins=[(j,i) for j in range(ny) for i in range(nx) if inside((x0+i,y0+j),G)]
        sl=np.array([math.hypot(gx[j,i],gy[j,i]) for j,i in ins]) if ins else np.array([0])
        print(f'{sid} {n:2d} green {len(G)}pts  pendiente media {sl.mean()*100:.1f}% max {sl.max()*100:.1f}%  dem {nx}x{ny}',flush=True)
        res.append({'n':n,'par':int(re.sub(r'\D','',h['tags'].get('par','0')) or 0),'green':G,'from':[round(ax/nn,3),round(ay/nn,3)],'f':feats,'dem':1})
        time.sleep(0.4)
    out.append({'id':sid,'name':name,'country':'EE. UU.','holes':res})
    json.dump(demout,open(f'dem/{sid}.json','w'),separators=(',',':'))
json.dump(out,open('us_courses_'+'_'.join(only)+'.json','w'),separators=(',',':'))
