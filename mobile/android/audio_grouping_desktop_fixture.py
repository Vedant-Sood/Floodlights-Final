#!/usr/bin/env python3
"""Extract desktop group literals with AST and generate ASCII score fixtures; stdlib only."""
import ast
from pathlib import Path
import sys

root=Path(__file__).resolve().parents[2]
source=root/'floodlight/core/hazards/audio.py'
tree=ast.parse(source.read_text())
assignment=next(x for x in tree.body if isinstance(x,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='_GROUPS' for t in x.targets))
class Names(ast.NodeTransformer):
 def visit_Attribute(self,node):
  if isinstance(node.value,ast.Name) and node.value.id=='HazardKind': return ast.copy_location(ast.Constant(node.attr),node)
  return self.generic_visit(node)
groups=ast.literal_eval(Names().visit(assignment.value))
cases=[[(f'prefix {pattern} suffix',.6)] for _,patterns in groups for pattern in patterns]
cases += [[('CAR ALARM',.7)],[('fire truck alarm',.9)],[('car alarm',.4),('honk',.8),('honk',.6)],
          [('Alarm',.7),('unknown',.9),('engine',.6)],[('rain',.9)],[('motor vehicle horn',.75)],
          [('alarm',0.0)]]
lines=['# score:ascii_label|...,expected_groups']
for labels in cases:
 out={}
 for label,score in labels:
  lower=label.casefold()
  for kind,patterns in groups:
   if any(p in lower for p in patterns): out[kind]=max(score,out.get(kind,0));break
 expected='|'.join(f'{kind}:{out[kind]}' for kind,_ in groups if kind in out) or '-'
 lines.append('|'.join(f'{score}:{label}' for label,score in labels)+'\t'+expected)
text='\n'.join(lines)+'\n'
fixture=Path(__file__).parent/'app/src/test/resources/audio-events/desktop-grouping.tsv'
if '--write' in sys.argv: fixture.write_text(text)
else: assert fixture.read_text()==text, 'desktop grouping fixture differs'
print(f'{len(cases)} desktop ASCII grouping cases verified')
