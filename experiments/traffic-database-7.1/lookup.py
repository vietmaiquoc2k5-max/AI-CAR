"""Offline candidates; ambiguous or incomplete context must never become an alert."""
import math
import json
from compact import unpack_coords, unpack_json


def heading(a,b):return math.degrees(math.atan2((b[0]-a[0])*math.cos(math.radians((a[1]+b[1])/2)),b[1]-a[1]))%360
def delta(a,b):return abs((a-b+180)%360-180)


def nearby(db,x,y,radius=50,table='road'):
    dy=radius/111320;dx=dy/math.cos(math.radians(y))
    return [r[0] for r in db.execute(f'SELECT id FROM {table}_index WHERE min_lon<=? AND max_lon>=? AND min_lat<=? AND max_lat>=?',(x+dx,x-dx,y+dy,y-dy))]


def match(db,x,y,course,radius=50,compact=True):
    hits=[];scale=math.cos(math.radians(y))
    for rid in nearby(db,x,y,radius):
        if compact:
            geom,oneway,layer,bridge,tunnel,rules,core=db.execute('SELECT geom,oneway,layer,bridge,tunnel,rules,core FROM roads WHERE id=?',(rid,)).fetchone()
            coords=unpack_coords(geom);tags=unpack_json(rules)
        else:
            geo,oneway,raw=db.execute('SELECT geometry,oneway,tags FROM roads WHERE id=?',(rid,)).fetchone()
            coords=json.loads(geo);tags=json.loads(raw);layer=tags.get('layer');bridge=tags.get('bridge');tunnel=tags.get('tunnel');core=1
        best=(float('inf'),None)
        for a,b in zip(coords,coords[1:]):
            ax=(a[0]-x)*111320*scale;ay=(a[1]-y)*111320
            bx=(b[0]-x)*111320*scale;by=(b[1]-y)*111320;dx=bx-ax;dy=by-ay
            denom=dx*dx+dy*dy
            if not denom:continue
            t=max(0,min(1,-(ax*dx+ay*dy)/denom));d=math.hypot(ax+t*dx,ay+t*dy)
            if d<best[0]:best=(d,heading(a,b))
        d,h=best
        if h is None or d>radius:continue
        conditional='oneway:conditional' in tags or oneway in ('reversible','alternating')
        if oneway=='-1' and not conditional:allowed=[(h+180)%360]
        elif (oneway in ('yes','1','true') or (oneway is None and tags.get('junction')=='roundabout')) and not conditional:allowed=[h]
        else:allowed=[h,(h+180)%360]
        error=min(delta(course,b) for b in allowed)
        if error<=45:hits.append({'road_id':rid,'distance_m':d,'heading_error':error,'layer':layer,'bridge':bridge,'tunnel':tunnel,'conditional_direction':conditional,'core':core})
    hits.sort(key=lambda r:(r['distance_m']+.2*r['heading_error'],r['road_id']))
    ambiguous=len([r for r in hits if r['distance_m']<8])>1
    return {'candidates':hits,'ambiguous':ambiguous,'usable_for_replay':bool(hits) and not ambiguous and not hits[0]['conditional_direction'],'warning_eligible':False}
