from PIL import Image, ImageDraw
import os
for name,size in [("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)]:
    d=f"app/src/main/res/mipmap-{name}"; os.makedirs(d,exist_ok=True)
    im=Image.new("RGBA",(size,size),(17,17,17,255)); dr=ImageDraw.Draw(im)
    s=size/192
    dr.rounded_rectangle([60*s,10*s,132*s,182*s],radius=max(2,int(18*s)),fill=(40,40,40),outline=(120,120,120),width=max(2,int(4*s)))
    dr.ellipse([84*s,24*s,108*s,48*s],fill=(211,47,47))
    for i,c in enumerate([(211,47,47),(46,125,50),(249,168,37),(21,101,192)]):
        x=(68+i*16)*s; dr.rectangle([x,60*s,x+12*s,72*s],fill=c)
    dr.ellipse([80*s,86*s,112*s,118*s],fill=(0,131,143))
    for r in range(3):
        for col in range(3):
            x=(70+col*20)*s; y=(128+r*16)*s
            dr.rectangle([x,y,x+14*s,y+10*s],fill=(90,90,90))
    im.save(f"{d}/ic_launcher.png")
print("icon ok")
