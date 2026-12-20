import sys,json,urllib.request,math,xml.etree.ElementTree as ET,time
def fetch(la,lo,r=1100):
    r=float(sys.argv[4]) if len(sys.argv)>4 else r
    dla=r/111320;dlo=r/(111320*math.cos(math.radians(la)))
    url=f'https://api.openstreetmap.org/api/0.6/map?bbox={lo-dlo:.5f},{la-dla:.5f},{lo+dlo:.5f},{la+dla:.5f}'
    req=urllib.request.Request(url,headers={'User-Agent':'putt-game/0.1'})
    x=ET.fromstring(urllib.request.urlopen(req,timeout=180).read())
    nodes={n.get('id'):(float(n.get('lat')),float(n.get('lon'))) for n in x.iter('node')}
    els=[];wayn={}
    for w in x.iter('way'):wayn[w.get('id')]=[nodes[n.get('ref')] for n in w.iter('nd') if n.get('ref') in nodes]
    for r in x.iter('relation'):
        t={k.get('k'):k.get('v') for k in r.iter('tag')}
        if t.get('leisure')=='golf_course':
            rings=[wayn[m.get('ref')] for m in r.iter('member') if m.get('type')=='way' and m.get('role')=='outer' and m.get('ref') in wayn]
            els.append({'type':'relation','tags':t,'rings':[[{'lat':a,'lon':b} for a,b in rg] for rg in rings]})
    for w in x.iter('way'):
        t={k.get('k'):k.get('v') for k in w.iter('tag')}
        g=t.get('golf');nat=t.get('natural')
        if t.get('leisure')=='golf_course':els.append({'type':'way','tags':t,'rings':[[{'lat':a,'lon':b} for a,b in wayn[w.get('id')]]]})
        if g in('hole','green','bunker','water_hazard','lateral_water_hazard') or nat=='water':
            geo=[{'lat':nodes[n.get('ref')][0],'lon':nodes[n.get('ref')][1]} for n in w.iter('nd') if n.get('ref') in nodes]
            els.append({'type':'way','tags':t,'geometry':geo})
    return {'elements':els}
if __name__=='__main__':
    n,la,lo=sys.argv[1],float(sys.argv[2]),float(sys.argv[3])
    d=fetch(la,lo);json.dump(d,open(f'osm/{n}.json','w'))
    h=[e for e in d['elements'] if e['tags'].get('golf')=='hole'];g=[e for e in d['elements'] if e['tags'].get('golf')=='green']
    print(n,[e['tags'].get('name') for e in d['elements'] if e['tags'].get('leisure')=='golf_course'],'holes',len(h),'greens',len(g),sorted({(e['tags'].get('ref'),e['tags'].get('name','')[:18]) for e in h},key=lambda x:int(x[0]) if (x[0] or '').isdigit() else 99)[:20])
