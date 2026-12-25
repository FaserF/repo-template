FROM python:3.14-alpine

WORKDIR /opt/pwa

RUN apk add --no-cache android-tools curl libjpeg-turbo zlib libpng && \
    pip install --no-cache-dir fastapi "uvicorn[standard]" pillow && \
    curl -fsSL "https://github.com/Genymobile/scrcpy/releases/download/v3.1/scrcpy-server-v3.1" -o /opt/pwa/scrcpy-server.jar && \
    test -s /opt/pwa/scrcpy-server.jar

COPY server.py /opt/pwa/server.py
COPY static /opt/pwa/static

RUN python3 - <<'PY'
from PIL import Image, ImageDraw
for sz in (192, 512):
    s = sz * 2
    img = Image.new("RGBA", (s, s), (11, 15, 25, 255))
    d = ImageDraw.Draw(img)
    p = int(s * 0.08)
    d.rounded_rectangle([p, p, s - p, s - p], radius=int(s * 0.22), fill=(17, 24, 39, 255))
    d.rounded_rectangle([int(s * 0.28), int(s * 0.14), int(s * 0.72), int(s * 0.86)], radius=int(s * 0.06), outline=(59, 130, 246, 255), width=int(s * 0.04))
    d.rounded_rectangle([int(s * 0.34), int(s * 0.24), int(s * 0.66), int(s * 0.74)], radius=int(s * 0.02), fill=(59, 130, 246, 80))
    d.ellipse([int(s * 0.46), int(s * 0.77), int(s * 0.54), int(s * 0.82)], fill=(59, 130, 246, 255))
    img.resize((sz, sz), Image.Resampling.LANCZOS).save(f"/opt/pwa/static/icon-{sz}.png", "PNG", optimize=True)
PY

EXPOSE 8000
CMD ["uvicorn", "server:app", "--host", "0.0.0.0", "--port", "8000"]
