"""Import the supplied grid and augment it with GeoNames cities15000 (CC BY 4.0)."""
from argparse import ArgumentParser
from datetime import datetime
import csv
import re
import sqlite3
import unicodedata
from pathlib import Path
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError
from zipfile import ZipFile

from pycountry import countries
from timezonefinder import TimezoneFinder

args = ArgumentParser()
for name in ('pack', 'geonames', 'legacy', 'output'):
    args.add_argument(name, type=Path)
a = args.parse_args()
aliases = dict(guinea_bissau='GW', saint_helena='SH', antigua_barbuda='AG', ashmore_cartier_islands='XA', bassas_de_india='XB', bosnia_herzegovina='BA',
 british_virgin_islands='VG', burma='MM', canada='CA', cape_verde='CV', clipperton_island='XC', cocos_islands='CC',
 congo_democratic_republic='CD', coral_sea_islands='XD', cote_dlvoire='CI', czech_republic='CZ', east_timor='TL',
 europa_island='XE', falkland_islands_malvinas='FK', french_southern_antarctic_lands='TF', glorioso_islands='XG',
 heard_island_mcdonald_islands='HM', iran='IR', jan_mayen='SJ1', juan_de_nova_island='XJ', laos='LA',
 lao_peoples_democratic_republic='LA', macau='MO', macedonia='MK', micronesia='FM', moldova='MD',
 netherlands_antilles='AN', no_mans_land='XN', north_korea='KP', oceans='XO', palestine='PS', paracel_islands='XP',
 pitcairn_islands='PN', reunion='RE', russia='RU', saint_kitts_nevis='KN', saint_pierre_miquelon='PM',
 saint_vincent_grenadines='VC', sao_tome_and_principe='ST', south_georgia_the_south_sandwitch_islands='GS',
 south_korea='KR', spratly_islands='XS', svalbard_and_jan_mayen='SJ', swaziland='SZ', syria='SY', taiwan='TW',
 tanzania='TZ', trinidad_tobago='TT', tromelin_island='XT', turkey='TR', turks_caicos_islands='TC',
 under_sea_features='XU', us_virgin_islands='VI', usa='US', vatican_city='VA', venezuela='VE', viet_nam='VN',
 wallis_futuna='WF', west_bank='PS1', yugoslavia='YU')
zones = TimezoneFinder(in_memory=True)
def zone(lat, lon, offset):
    name = zones.timezone_at(lat=lat, lng=lon)
    try:
        if name:
            ZoneInfo(name)
            return {'Europe/Kyiv':'Europe/Kiev', 'America/Nuuk':'America/Godthab'}.get(name, name)
    except ZoneInfoNotFoundError:
        pass
    minutes = round(abs(offset) * 60)
    return f'{"+" if offset >= 0 else "-"}{minutes // 60:02}:{minutes % 60:02}'

def norm(name):
    return ''.join(c for c in unicodedata.normalize('NFKD', name.casefold()) if not unicodedata.combining(c)).strip()

def cyrillic(name, tajik=False):
    base = norm(name)
    if not any('a' <= ch <= 'z' for ch in base):
        return name
    endings = {'sh':'ш','kh':'х','ch':'ч','zh':'ж','ya':'я','yu':'ю','yo':'ё','ts':'ц','ng':'нг','th':'т','ph':'ф'}
    for latin, cyr in endings.items():
        base = base.replace(latin,cyr)
    values = 'абкдефгхийклмнопкрстуввхыз'
    changes = dict(zip('abcdefghijklmnopqrstuvwxyz',values))
    changes['j'] = 'ҷ' if tajik else 'дж'
    changes['q'] = 'қ' if tajik else 'к'
    return re.sub(r'(^|[ -])([а-яёҷқ])',lambda m: m[1]+m[2].upper(), ''.join(changes.get(ch,ch) for ch in base))

def fallback(timezone):
    if timezone[0] in '+-':
        return timezone
    offset = round(datetime.now(ZoneInfo(timezone)).utcoffset().total_seconds() / 60)
    return f'{"+" if offset >= 0 else "-"}{abs(offset) // 60:02}:{abs(offset) % 60:02}'

def legacy_rows():
    for country,en,ru,tg,lat,lon,tz in csv.reader(a.legacy.read_text().splitlines(), delimiter='\t'):
        yield country,en,ru,tg,float(lat),float(lon),tz

old = list(legacy_rows())
translated = {}
for country,en,ru,tg,*_ in old:
    for label in [en, re.split(r'[/\(]', en)[0], *re.findall(r'\(([^)]+)\)',en)]:
        translated[country,norm(label)] = ru,tg

translations = {
 'XA': ('Острова Ашмор и Картье', 'Ҷазираҳои Ашмор ва Карте'),
 'XB': ('Бассас-да-Индия', 'Бассас-да-Ҳинд'),
 'XC': ('Остров Клиппертон', 'Ҷазираи Клиппертон'),
 'XD': ('Острова Кораллового моря', 'Ҷазираҳои баҳри Марҷон'),
 'XE': ('Остров Европа', 'Ҷазираи Европа'),
 'XG': ('Острова Глорьёз', 'Ҷазираҳои Глорйёз'),
 'XJ': ('Остров Жуан-ди-Нова', 'Ҷазираи Жуан-ди-Нова'),
 'XN': ('Нейтральные территории', 'Минтақаҳои бетараф'),
 'XO': ('Океаны', 'Уқёнусҳо'),
 'XP': ('Парасельские острова', 'Ҷазираҳои Парасел'),
 'XS': ('Острова Спратли', 'Ҷазираҳои Спратли'),
 'XT': ('Остров Тромлен', 'Ҷазираи Тромлен'),
 'XU': ('Подводные объекты', 'Мавзеъҳои зериобӣ'),
 'SJ1': ('Ян-Майен', 'Ян-Майен'),
 'PS1': ('Западный берег Иордана', 'Соҳили ғарбии Урдун'),
 'AN': ('Нидерландские Антильские острова', 'Ҷазираҳои Антили Нидерланд'),
 'YU': ('Югославия (исторический раздел)', 'Югославия (бахши таърихӣ)'),
 'XK': ('Косово', 'Косово')
}
rows = []
regions = {}
with ZipFile(a.pack) as pack:
    for filename in sorted(pack.namelist()):
        if not filename.startswith('cities/') or filename.endswith(('_index.txt', '/countries.txt')):
            continue
        slug = re.sub(r'[12]$', '', Path(filename).stem)
        country = aliases.get(slug)
        if not country:
            country = countries.lookup(slug.replace('_', ' ')).alpha_2
        regions[country] = slug.replace('_',' ').title()
        raw = pack.read(filename)
        try:
            source = raw.decode('utf-8-sig')
        except UnicodeDecodeError:
            source = raw.decode('cp1252',errors='replace')
        for parts in csv.reader(source.splitlines()):
            if not parts:
                continue
            name, region = ', '.join(parts[:-5]).strip(), parts[-5].strip()
            lat, lon, offset, dst = map(float, parts[-4:])
            ru, tg = translated.get((country,norm(name)), ('',''))
            rows.append((country,name,ru,tg,region,lat,lon,zone(lat,lon,offset),'pack'))

assert len(rows) == 25746 and len(regions) == 252, (len(rows),len(regions))
seen = {(country,norm(name)) for country,name,*_ in rows}
for country,name,ru,tg,lat,lon,tz in old:
    if country in regions and (country,norm(name)) not in seen:
        seen.add((country,norm(name)))
        rows.append((country,name,ru,tg,'',lat,lon,tz,'RC1'))
with ZipFile(a.geonames) as atlas:
    data = [line.split('\t') for line in atlas.read('cities15000.txt').decode('utf-8').splitlines()]
new_codes = {'ME', 'SS', 'XK'}
assert not new_codes.intersection(regions)
locale_names = {'ME':'Montenegro','SS':'South Sudan','XK':'Kosovo'}
options = sorted(data, key=lambda city: (city[8] not in new_codes, -int(city[14]), int(city[0])))
for city in options:
    country, name = city[8], city[1]
    if country not in regions and country not in new_codes:
        continue
    if (country,norm(name)) in seen:
        continue
    if not city[17]:
        continue
    tz = {'Europe/Kyiv':'Europe/Kiev', 'America/Nuuk':'America/Godthab'}.get(city[17],city[17])
    ZoneInfo(tz)
    regions.setdefault(country, locale_names.get(country, country))
    rows.append((country,name,'','',city[10],float(city[4]),float(city[5]),tz,'GeoNames:' + city[0]))
    seen.add((country,norm(name)))
    if len(rows) == 26144:
        break
assert len(rows) == 26144 and len(regions) == 255, (len(rows),len(regions))
a.output.unlink(missing_ok=True)
with sqlite3.connect(a.output) as db:
    db.executescript('''
      CREATE TABLE country (code TEXT PRIMARY KEY, en TEXT NOT NULL, ru TEXT NOT NULL, tg TEXT NOT NULL);
      CREATE TABLE city (id INTEGER PRIMARY KEY, country TEXT NOT NULL, en TEXT NOT NULL, ru TEXT NOT NULL,
        tg TEXT NOT NULL, region TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, zone TEXT NOT NULL, fallback TEXT NOT NULL,
        source TEXT NOT NULL, search TEXT NOT NULL, sorted TEXT NOT NULL);
      CREATE INDEX city_by_country ON city(country, sorted, id);
      CREATE INDEX city_by_name ON city(sorted, id);
    ''')
    db.executemany('INSERT INTO country VALUES(?,?,?,?)', [(k,v,*translations.get(k,('',''))) for k,v in sorted(regions.items())])
    db.executemany('INSERT INTO city VALUES(NULL,?,?,?,?,?,?,?,?,?,?,?,?)', [
        (country,en,ru or cyrillic(en),tg or cyrillic(en,True),region,lat,lon,tz,fallback(tz),src,
         norm(' '.join((en,ru or cyrillic(en),tg or cyrillic(en,True),region))),norm(en))
        for country,en,ru,tg,region,lat,lon,tz,src in rows
    ])
    print(db.execute('SELECT source, COUNT(*) FROM city GROUP BY CASE WHEN source LIKE "GeoNames:%" THEN "GeoNames" ELSE source END').fetchall())
    print(db.execute('SELECT COUNT(*) FROM city WHERE country="TJ"').fetchone())
