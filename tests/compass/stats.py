from pathlib import Path
import json, math,statistics
D=Path(__file__).resolve().parent
for label in ['baseline', 'finalmeter', 'ab-gpt', 'ab-ours2', 'easytier']:
    data=[json.loads((D/f'{label}-{i}.json').read_text()) for i in range(2)]
    rtts=[b[point][0] for b in data for point in ['start','end']]
    print(label,'clock round trips ms',rtts)
    for ids in [['5572'],['5574'],['5572','5574']]:
        samples=[v for b in data for s in ids for v in b['clients'][s]['age']]
        durations=[t-a for b in data for s in ids for a,t,_ in b['clients'][s]['raw']]
        vals=sorted(v for v in samples if v is not None)
        if not vals: print(ids,'NO VALUES');continue
        print(ids,'valid',len(vals),'total',len(samples),'median',statistics.median(vals),'p95',vals[math.ceil(.95*len(vals))-1],'range',min(vals),max(vals),'median screenshot',statistics.median(durations))
