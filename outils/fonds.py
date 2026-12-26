# The backgrounds of the PC page, drawn from nothing but formulas.
# Needs numpy and Pillow. Usage: python3 outils/fonds.py FOLDER
import numpy as np, sys
from PIL import Image
W,H=2560,1440
y,x=np.mgrid[0:H,0:W].astype(np.float32); u=x/W; v=y/H; a=W/H
hexa=lambda h:np.array([int(h[i:i+2],16) for i in (0,2,4)],np.float32)/255
lin=lambda c:c**2.2
def ramp(t,stops):
    t=np.clip(t,0,1); ps=[p for p,_ in stops]; cs=np.array([lin(hexa(c)) for _,c in stops])
    return np.stack([np.interp(t,ps,cs[:,i]) for i in range(3)],-1).astype(np.float32)
def sm(a0,b0,t): t=np.clip((t-a0)/(b0-a0),0,1); return t*t*(3-2*t)
def mix(a0,b0,t): return a0+(b0-a0)*(t[...,None] if np.ndim(t)==2 else t)
def glow(cx,cy,r,s=1): return np.exp(-(((u-cx)*a)**2+((v-cy)*s)**2)/(r*r))
def noise1(n,seed,octs=6,base=3,fall=.5):
    r=np.random.default_rng(seed); t=np.linspace(0,1,n); o=np.zeros(n); amp=1
    for k in range(octs):
        m=base*2**k; p=r.uniform(-1,1,m+3); s=t*m; i=s.astype(int); f=s-i; f=f*f*(3-2*f); o+=amp*(p[i]*(1-f)+p[i+1]*f); amp*=fall
    return o
def noise2(w,h,seed,octs=4,base=3,fall=.5):
    r=np.random.default_rng(seed); o=np.zeros((H,W),np.float32); amp=1
    for k in range(octs):
        m=w*2**k; q=h*2**k; g=Image.fromarray(r.uniform(-1,1,(q+2,m+2)).astype(np.float32)); o+=amp*np.asarray(g.resize((W,H),Image.BICUBIC)); amp*=fall
    return o
OUT=sys.argv[1]
def save(name,c):
    c=np.clip(c,0,1)**(1/2.2); r=np.random.default_rng(7); c=c*255+r.uniform(-.9,.9,(H,W,1)).astype(np.float32)
    Image.fromarray(np.clip(c+.5,0,255).astype(np.uint8)).save(f'{OUT}/{name}.webp',quality=82,method=6)

def lagon():
    n=noise2(2,2,21,2); c=ramp(v*.75+u*.25+.09*n,[(0,'06283f'),(.4,'0a5a72'),(.7,'149a94'),(1,'0b4a63')])
    c=mix(c,c*0+lin(hexa('5fe0c0')),glow(.78,.3,.42)*.5); c=mix(c,c*0+lin(hexa('123a8c')),glow(.15,.95,.7)*.62); return c
def dunes():
    c=ramp(v,[(0,'243a63'),(.35,'8a6a86'),(.58,'f0a878'),(1,'f0a878')]); c=mix(c,c*0+lin(hexa('ffd9a0')),glow(.3,.5,.3)*.7)
    X=np.linspace(0,1,W)
    for b,h,f,ph,lit,dark in ((.58,.045,1.3,.4,'d98f6c','9a5a5c'),(.68,.08,.95,2.2,'cf7d58','7a4250'),(.82,.11,.8,4.1,'b9623f','552c40'),(1.0,.13,.62,.2,'8c4433','2f1a30')):
        s=X*f*2*np.pi+ph; crest=b-h*(np.abs(np.sin(s/2))**1.6*1.5-.4+.12*np.sin(s*1.7)); g=np.gradient(crest)*W
        m=sm(-1.3/H,1.3/H,v-crest[None,:]); d=np.clip(v-crest[None,:],0,1)
        # the shadowed side follows the crest and fades as the sand goes down
        sh=np.clip(.5+g[None,:]*1.5+.9*d*np.sin(s)[None,:],0,1); sh=sh*sh*(3-2*sh)
        rip=.018*np.sin((v*900+18*np.sin(u*14+ph)+u*160))*np.clip(1-d*3,0,1)*(H/1440)
        k=mix(np.broadcast_to(lin(hexa(lit)),c.shape),np.broadcast_to(lin(hexa(dark)),c.shape),np.clip(sh*.85+d*.9+rip,0,1)); c=mix(c,k,m)
    return c*.86
def silk(freq,warp,seed,cols,light=(.55,-.8),spec=.5,pw=26,rot=.5):
    X=u*a; q=X*np.cos(rot)+v*np.sin(rot); w=-X*np.sin(rot)+v*np.cos(rot)
    h=w*freq+warp*np.sin(q*2.1+w*1.4+seed)+warp*.45*np.sin(q*4.3-w*2.2+seed*1.7)
    z=np.sin(h)+.35*np.sin(h*2+q*1.8)
    gy,gx=np.gradient(z,1/H); L=np.sqrt(gx*gx*.02+gy*gy*.02+1); nx,ny=-gx*.1414/L,-gy*.1414/L; nz=1/L
    l=np.array([*light,.75]); l/=np.linalg.norm(l); d=np.clip(nx*l[0]+ny*l[1]+nz*l[2],0,1)
    hh=l+np.array([0,0,1]); hh/=np.linalg.norm(hh); s=np.clip(nx*hh[0]+ny*hh[1]+nz*hh[2],0,1)**pw
    t=.5+.36*np.sin(q*1.3+seed)+.14*z/1.35; c=ramp(t,cols)*(.12+1.0*d**1.5)[...,None]
    return c+lin(hexa(cols[-1][1]))*(s*spec)[...,None]
def braise(): return silk(3.6,1.7,4.4,[(0,'4a1259'),(.4,'a3255f'),(.7,'e8604a'),(1,'ffc58a')],light=(-.6,-.7),rot=-.45)
ALL=dict(lagon=lagon,braise=braise,dunes=dunes)
for n in ALL: save(n,ALL[n]())
