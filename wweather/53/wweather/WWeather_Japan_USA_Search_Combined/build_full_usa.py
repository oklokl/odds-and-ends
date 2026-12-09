"""Optional desktop-only enrichment. Python 3 standard library, no API key.
Run from this folder: py build_full_usa.py --download
Or provide the official downloaded files using --places, --counties, --zcta.
"""
import argparse,csv,io,zipfile,urllib.request,pathlib,collections,re,sys
ROOT=pathlib.Path(__file__).resolve().parent
URLS={
 'places':'https://www2.census.gov/programs-surveys/popest/datasets/2020-2025/cities/totals/sub-est2025.csv',
 'counties':'https://www2.census.gov/programs-surveys/popest/datasets/2020-2025/counties/totals/co-est2025-alldata.csv',
 'zcta':'https://www2.census.gov/geo/docs/maps-data/data/gazetteer/2026_Gazetteer/2026_Gaz_zcta_national.zip',
 'labels':'https://download.geonames.org/export/zip/US.zip'}
def fetch(key):
 d=ROOT/'sources';d.mkdir(exist_ok=True);p=d/URLS[key].split('/')[-1]
 if not p.exists():
  print('Downloading',URLS[key],flush=True)
  req=urllib.request.Request(URLS[key],headers={'User-Agent':'WWeather desktop dataset builder/1.0'})
  with urllib.request.urlopen(req,timeout=90) as r: data=r.read()
  if len(data)<100 or data.lstrip().startswith(b'<'):raise ValueError('Unexpected download response')
  temp=p.with_suffix(p.suffix+'.part');temp.write_bytes(data);temp.replace(p)
 return p

def textfile(p):
 b=pathlib.Path(p).read_bytes()
 for enc in ('utf-8-sig','cp1252','latin-1'):
  try:return b.decode(enc)
  except UnicodeDecodeError:pass

def rows(p):return csv.DictReader(io.StringIO(textfile(p)))
def tab_rows(p):
 with zipfile.ZipFile(p) as z:
  candidates=[n for n in z.namelist() if n.lower().endswith('.txt') and 'readme' not in n.lower() and not n.startswith('__MACOSX')]
  if len(candidates)!=1:raise ValueError(f'Expected one data TXT in {p}: {candidates}')
  return list(csv.reader(io.StringIO(z.read(candidates[0]).decode('utf-8-sig')),delimiter='\t'))
def integer(v):
 try:
  n=int(v);return n if n>=0 else None
 except (ValueError,TypeError):return None

def population_map(places,counties):
 result={}
 for x in rows(places):
  if x['SUMLEV'].strip()!='162':continue # complete incorporated place, never county parts
  p=integer(x['POPESTIMATE2025']);state=x['STATE'].strip().zfill(2);place=x['PLACE'].strip().zfill(5)
  if p is not None and place!='00000':result['place',state+place]=p
 for x in rows(counties):
  if x['SUMLEV'].strip().zfill(3)!='050':continue
  p=integer(x['POPESTIMATE2025']);state=x['STATE'].strip().zfill(2);county=x['COUNTY'].strip().zfill(3)
  if p is not None and county!='000':result['county',state+county]=p
 if not result:raise ValueError('No valid population data')
 return result

def enrich(base,pops):
 rr=list(rows(base));fields=list(rr[0]);updated=0
 for x in rr:
  k=(x['region_type'],x['geoid']);p=pops.get(k)
  if p is not None:x['population']=str(p);x['population_year']='2025';updated+=1
  known=integer(x['population'])
  x['search_priority']=str(2 if known is not None and known>=100000 and x['region_type']=='place' else 1 if x['region_type']=='place' and not x['official_name'].endswith(' CDP') else 0)
 rr.sort(key=lambda x:(0 if x['region_type']=='place' else 1,-int(x['search_priority']),-int(x['population'] or -1),x['state_code'],x['name'].casefold(),x['geoid']))
 return fields,rr,updated

def postal(zcta,labels=None):
 lookup=collections.defaultdict(set)
 if labels:
  for x in tab_rows(labels):
   if len(x)>=12 and x[0]=='US' and re.fullmatch(r'\d{5}',x[1]):lookup[x[1]].add((x[4],x[3],x[2]))
 table=tab_rows(zcta);header=[s.strip() for s in table[0]];idx={n:header.index(n) for n in ('GEOID','INTPTLAT','INTPTLONG')};out=[];seen=set()
 for line in table[1:]:
  if not line or len(line)<=max(idx.values()):continue
  code=line[idx['GEOID']].strip();lat=line[idx['INTPTLAT']].strip();lon=line[idx['INTPTLONG']].strip()
  if not re.fullmatch(r'\d{5}',code) or code in seen:raise ValueError(f'Invalid or repeated ZCTA: {code}')
  if not (-90<=float(lat)<=90 and -180<=float(lon)<=180):raise ValueError('Invalid coordinates')
  ls=lookup.get(code,set());states={(s,n) for s,n,_ in ls};sc,st=next(iter(states)) if len(states)==1 else ('','');name=' / '.join(sorted({p for _,_,p in ls if p}))
  # US is the app's search group; ZCTA also includes US territories. No guessed state/name.
  out.append(dict(country_code='US',state_code=sc,state=st,postal_code=code,place_name=name,latitude=lat,longitude=lon,coordinate_source='US Census 2026 ZCTA'))
  seen.add(code)
 return sorted(out,key=lambda x:x['postal_code'])

def write(p,fields,rr):
 tmp=p.with_suffix('.tmp')
 with tmp.open('w',encoding='utf-8',newline='') as f:
  w=csv.DictWriter(f,fieldnames=fields,lineterminator='\n');w.writeheader();w.writerows(rr)
 tmp.replace(p)

def main():
 a=argparse.ArgumentParser(description=__doc__);a.add_argument('--download',action='store_true');a.add_argument('--places',type=pathlib.Path);a.add_argument('--counties',type=pathlib.Path);a.add_argument('--zcta',type=pathlib.Path);a.add_argument('--labels',type=pathlib.Path);a.add_argument('--out',type=pathlib.Path,default=ROOT/'full');args=a.parse_args()
 out=args.out;out.mkdir(parents=True,exist_ok=True)
 def get(key):return getattr(args,key) or (fetch(key) if args.download else None)
 places,counties,zcta=get('places'),get('counties'),get('zcta')
 if not all((places,counties,zcta)):a.error('Use --download, or specify --places --counties --zcta (and optionally --labels).')
 try:labels=get('labels')
 except Exception as e:print('Optional postal labels unavailable; ZIP search still works:',e);labels=None
 fields,rr,n=enrich(ROOT/'usa_all_2026.csv',population_map(places,counties));pp=postal(zcta,labels)
 if len(rr)!=35585 or n<10000 or len(pp)<30000:raise ValueError(f'Unexpected coverage; no output CSV written: {len(rr)}, {n}, {len(pp)}')
 write(out/'usa_all_2026.csv',fields,rr);write(out/'usa_postal_codes.csv',list(pp[0]),pp)
 print(f'Finished: {len(rr)} existing regions; {n} official population matches; {len(pp)} ZCTAs; output {out}')
 print('Blank population = unavailable (CDPs, changed IDs, etc.); ZIP codes without ZCTA are not covered.')
if __name__=='__main__':main()
