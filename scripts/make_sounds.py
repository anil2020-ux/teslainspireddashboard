#!/usr/bin/env python3
"""Soft bell sounds for the speed warning (needs numpy)."""
import numpy as np, wave, os
R=44100
def note(f,t0,total,decay=5.0,amp=1.0):
    t=np.arange(int(R*total))/R; x=t-t0; on=x>=0; x=np.where(on,x,0)
    env=np.minimum(x/0.006,1)*np.exp(-x*decay)
    return on*amp*env*(np.sin(2*np.pi*f*x)+.28*np.sin(4*np.pi*f*x)*np.exp(-x*6)+.1*np.sin(2*np.pi*f*3.01*x)*np.exp(-x*12))
def save(n,s):
    s=s/np.abs(s).max()*0.85; f=int(R*.05); s[-f:]*=np.linspace(1,0,f)
    with wave.open(os.path.join(os.path.dirname(__file__),'../app/src/main/res/raw',n+'.wav'),'wb') as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(R); w.writeframes((s*32767).astype('<i2').tobytes())
save('ding',note(784,0,1.0)+note(1046.5,.16,1.0))
save('chime',note(659.3,0,1.3,4)+note(784,.13,1.3,4)+note(987.8,.26,1.3,4))
