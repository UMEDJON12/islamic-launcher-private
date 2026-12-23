"""Compile four supplied azkar collections and the reviewed Russian/Tajik translations."""
import csv
import re
import sys
import unicodedata
from pathlib import Path
from zipfile import ZipFile

names = ('morning','evening','after_prayer','before_sleep')
pairs = {}
translations = Path(__file__).with_name('dhikr') / 'ru-tg.tsv'
for group,ix,count,ru,tg in csv.reader(translations.read_text().splitlines(), delimiter='\t'):
    pairs[group,int(ix)] = count,ru,tg
for number in (3,6,7,9,10,11,12,13,14,15,16):
    pairs['evening',number] = pairs['morning',18 if number == 16 else number]
pairs['before_sleep',6] = pairs['morning',10]
canonical = Path(__file__).with_name('dhikr') / 'quran.tsv'
expanded = {}
for line in canonical.read_text().splitlines():
    index,ar,roman,en,ru,tg = line.split('\t')
    expanded[int(index)] = ar,roman,en,ru,tg
pack = ZipFile(sys.argv[1])
with open(sys.argv[2],'w',encoding='utf-8',newline='') as out:
    result = csv.writer(out,delimiter='\t',lineterminator='\n',quoting=csv.QUOTE_NONE)
    for group,name in enumerate(names):
        lines = pack.read(f'azkar_reference/{group}_{name}.txt').decode('utf-8-sig').splitlines()
        assert len(lines)%3 == 0
        for j in range(0,len(lines),3):
            i=j//3+1
            ar,roman,en = [re.sub(r'\s+',' ',x).strip() for x in lines[j:j+3]]
            count,ru,tg = pairs[name,i]
            ar, _, reference = ar.partition('[')
            ar = unicodedata.normalize('NFC', ar.replace('ـ','')).replace('وَأَنَّ ُ','وَأَنَّ').replace('أَعُوذُبِكَ','أَعُوذُ بِكَ')
            if group == 2 and i in expanded:
                ar,roman,en,ru,tg = expanded[i]
            en = en.replace('Your angles', 'Your angels')
            if group == 3 and i == 4:
                en = 'In Your name, O Allah, I die and live.'
            result.writerow([group,count,re.sub(r'^\d+-\s*','',ar.strip()),roman,en,ru,tg,f'{group}-{i}',reference.rstrip(']')])
    legacy = Path(__file__).with_name('dhikr') / 'legacy-sleep.tsv'
    for index, line in enumerate(legacy.read_text().splitlines(), 8):
        result.writerow(line.split('	') + [f'3-{index}', ''])
