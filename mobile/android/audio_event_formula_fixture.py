#!/usr/bin/env python3
"""Generate score-only fixtures for desktop audio temporal rule; no NumPy/runtime."""
from collections import deque
from pathlib import Path
import sys

kinds=('HORN','SIREN','ALARM','SHOUT','GLASS_BREAK')
cases={
 'two_of_three':[(960,{'SIREN':.6}),(1440,{}),(1920,{'SIREN':.7}),(2400,{})],
 'strong_horn':[(960,{'HORN':.8}),(1440,{'HORN':.79}),(1920,{'HORN':.0})],
 'gap_boundary':[(960,{'SHOUT':.7}),(1960,{'SHOUT':.8}),(2961,{'SHOUT':.9})],
 'independent_groups':[(960,{'ALARM':.6,'GLASS_BREAK':.2}),(1440,{'ALARM':.7,'GLASS_BREAK':.8}),(1920,{'GLASS_BREAK':.7})],
}
lines=['# group,sequence,end_ms,scores,expected']
for group,steps in cases.items():
 history=deque(maxlen=3); previous=None
 for seq,(end,scores) in enumerate(steps):
  if previous is not None and end-previous>1000: history.clear()
  previous=end; history.append(scores); events=[]
  for kind in kinds:
   current=scores.get(kind,0)
   if current<=0 or current<.5: continue
   hits=[row.get(kind,0) for row in history if row.get(kind,0)>0]
   qualifying=[x for x in hits if x>=.5]
   if len(qualifying)<2 and not (kind=='HORN' and current>=.8): continue
   events.append(f'{kind}:{max(qualifying)}')
  encoded='|'.join(f'{k}:{v}' for k,v in scores.items()) or '-'
  lines.append(f'{group},{seq},{end},{encoded},{"|".join(events) or "-"}')
result='\n'.join(lines)+'\n'
fixture=Path(__file__).parent/'app/src/test/resources/audio-events/desktop-rule-subset.csv'
if '--write' in sys.argv:
 fixture.parent.mkdir(parents=True,exist_ok=True);fixture.write_text(result)
else: assert fixture.read_text()==result, 'fixture differs from documented temporal rule'
print(f'{len(lines)-1} generated audio temporal steps verified')
