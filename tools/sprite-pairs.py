#!/usr/bin/env python3
# Pairs the sprites of two frames and checks the middle against the real frame between them (frame generation, 2026-12-25).
# sprite-pairs.py <file of NVK_SPRITE_DUMP=file,tick,frames>...  Needs python3-numpy.
import collections, struct, sys
import numpy as np
H=struct.Struct('<8s18I40s40s')
def load(p):
    d=open(p,'rb').read(); o=0; frames=[]; cur=[]
    while o<len(d):
        v=H.unpack_from(d,o); o+=H.size
        k=dict(zip('magic kind count first instances fbo stride nattr w h blend tex vbytes ibytes ubytes s0 s1 s2 s3 vs fs'.split(),v))
        if k['magic'][:4]==b'FRAM': frames.append((k['count'],cur)); cur=[]; continue
        for n in('vs','fs'): k[n]=k[n].split(b'\0')[0].decode()
        for n,b in(('u','ubytes'),('v','vbytes'),('i','ibytes')): k[n]=d[o:o+k[b]]; o+=k[b]
        cur.append(k)
    return frames
S=lambda x:x.split('/')[-1]
def world(fr):
    """quads of the scene: everything into the scene target before the light pass"""
    end=next(i for i,k in enumerate(fr) if S(k['fs']).startswith('game'))
    # the scene's target: the biggest number of sprite draws before it
    c=collections.Counter()
    for k in fr[:end]:
        if S(k['vs'])=='sprite.vert': c[k['fbo']]+=k['count']
    fb=c.most_common(1)[0][0]; out=[]
    for di,k in enumerate(fr[:end]):
        if k['fbo']!=fb or k['stride']!=24 or k['vs'].count('tiles') or not k['v']: continue
        if not k['i']: continue
        a=np.frombuffer(k['v'],np.uint8).reshape(-1,24); ix=np.frombuffer(k['i'],np.uint32)-k['first']
        q=ix.reshape(-1,6)[:,0]//4*4 if len(ix)%6==0 else None
        if q is None: continue
        q=q[(q+3)<len(a)]
        pos=a[:,:8].copy().view(np.float32).reshape(-1,2)
        rest=a[:,8:].copy()
        for b in q: out.append((k['tex'],S(k['fs']),pos[b:b+4],rest[b:b+4]))
    return fb,out
def arrays(fr):
    fb,w=world(fr); n=len(w)
    P=np.array([q[2] for q in w]); R=np.array([q[3] for q in w]); uv=R[:,:,:8].copy().view(np.float32).reshape(n,4,2)
    tint=R[:,0,8:12].astype(int); extra=R[:,0,12:16].copy().view(np.uint32)[:,0]
    prog=[(q[0],q[1]) for q in w]
    c=P.mean(1); a=P[:,3]-P[:,0]; b=P[:,2]-P[:,1]
    area=np.abs((P[:,1,0]-P[:,0,0])*(P[:,2,1]-P[:,0,1])-(P[:,1,1]-P[:,0,1])*(P[:,2,0]-P[:,0,0]))
    vis=(P[:,:,0].max(1)>0)&(P[:,:,0].min(1)<1216)&(P[:,:,1].max(1)>0)&(P[:,:,1].min(1)<512)
    return dict(P=P,uv=uv,tint=tint,extra=extra,prog=prog,c=c,area=area,vis=vis,n=n)
def keys(A,anim=False):
    size=np.round(np.hypot(*(A['P'][:,1]-A['P'][:,0]).T)).astype(int)
    return [ (A['prog'][i],A['uv'][i].tobytes(),int(A['extra'][i])) for i in range(A['n'])]
def camera(A,B,ka,kb):
    """the shift of keys that are there once in both"""
    ca=collections.Counter(ka); cb=collections.Counter(kb); ib={k:i for i,k in enumerate(kb)}
    d=[B['c'][ib[k]]-A['c'][i] for i,k in enumerate(ka) if ca[k]==1 and cb.get(k)==1]
    d=np.round(np.array(d)*4)/4
    v,c=np.unique(d,axis=0,return_counts=True); m=v[c.argmax()]
    near=np.abs(d-m).max(1)<0.6
    return m,len(d),near.mean()
def match(A,B,maxmove=40,other=7.0):
    """the cheapest pairs first: how far it goes in the world, and more if the picture is another one (an animation)"""
    ka,kb=keys(A),keys(B); cam,u,_=camera(A,B,ka,kb)
    M=-np.ones(A['n'],int); how=np.zeros(A['n'],int); usedb=np.zeros(B['n'],bool)
    cb=collections.Counter(kb); ca=collections.Counter(ka)
    pj=collections.defaultdict(list)
    for j in range(B['n']): pj[B['prog'][j]].append(j)
    pj={k:np.array(v) for k,v in pj.items()}
    KB=np.array([hash(k) for k in kb])
    cand=[]
    for i in range(A['n']):
        L=pj.get(A['prog'][i])
        if L is None: continue
        d=np.hypot(*(B['c'][L]-A['c'][i]-cam).T); near=d<maxmove
        same=KB[L]==hash(ka[i])
        if same.any() and ca[ka[i]]==1 and cb[ka[i]]==1 and A['area'][i]>900: near|=same&(d<200)   # there once: may go far
        L=L[near]; d=d[near]; same=same[near]
        ra=np.abs(np.log((B['area'][L]+1)/(A['area'][i]+1)))
        cost=d+np.where(same,0,other+25*ra+0.01*np.abs(L-i)); ok=same|((ra<.5)&(d<24))
        o=np.where(ok)[0]; o=o[cost[o].argsort()[:6]]
        cand+=[(cost[x],i,L[x],1 if same[x] else 2) for x in o]
    for c,i,j,h in sorted(cand):
        if M[i]<0 and not usedb[j]: M[i]=j; usedb[j]=1; how[i]=h
    return M,how,cam
if __name__=='__main__':
    tot=[]
    for path in sys.argv[1:]:
        f=load(path); F=[arrays(fr) for t,fr in f]; st=[camera(F[i],F[i+1],keys(F[i]),keys(F[i+1]))[0] for i in range(len(F)-1)]
        for i in range(0,len(F)-2,2):
            A,N,B=F[i:i+3]
            if np.abs(st[i]-st[i+1]).max()>1.6: continue      # the frame between is not in the middle
            M,how,cam=match(A,B); v=A['vis']; ar=np.minimum(A['area'],60000); ok=v&(M>=0)
            nz=(ar*v).sum(); pj=collections.defaultdict(list)
            for j,p in enumerate(N['prog']): pj[p].append(j)
            pj={k:np.array(x) for k,x in pj.items()}; e=np.full(A['n'],np.nan); mv=np.zeros(A['n'])
            for q in np.where(ok)[0]:
                pred=(A['P'][q]+B['P'][M[q]])/2; L=pj.get(A['prog'][q])
                if L is None: continue
                e[q]=np.abs(N['P'][L]-pred).max((1,2)).min(); mv[q]=np.abs(B['c'][M[q]]-A['c'][q]-cam).max()
            go=ok&(mv>.6)&~np.isnan(e); z=ok&~np.isnan(e)
            r=[v.sum(),(v&(how==1)).sum()/v.sum(),(v&(how==2)).sum()/v.sum(),(ar*(v&(M<0))).sum()/nz,np.mean(e[z]<=1.5),go.sum(),np.mean(e[go]<=1.5) if go.any() else 1,np.mean(e[go]<=4) if go.any() else 1,(ar*z*(e>4)).sum()/nz]
            tot.append(r); print(path.split('/')[-1],"camera",cam,"sprites %d: same %.1f%% animated %.1f%%, none (area) %.1f%% | all within 1.5 px %.1f%% | moving %d: 1.5 px %.0f%%, 4 px %.0f%% | wrong area %.2f%%"%(r[0],r[1]*100,r[2]*100,r[3]*100,r[4]*100,r[5],r[6]*100,r[7]*100,r[8]*100))
