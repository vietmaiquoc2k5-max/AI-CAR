"""Evaluate real MP4 with supplied human-reviewed, frame-indexed boxes.
Usage: python evaluate_video.py video.mp4 human_labels.json
Labels: {"provenance":"human review...", "frames":[{"frame_index":0,
"gt":[[[x1,y1,x2,y2],"RED"]]}]}. All visible lights must be annotated
on each reviewed frame; an empty list is an explicit reviewed negative.
Never use detector predictions to create labels. No sample labels are fabricated.
"""
import argparse
import hashlib
import json
from pathlib import Path
import time
import cv2
from hybrid import Hybrid
from evaluate import summarize
import adapters as a


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('video',type=Path)
    parser.add_argument('labels',type=Path)
    args=parser.parse_args()
    annotations=json.loads(args.labels.read_text(encoding='utf-8-sig'))
    if not annotations.get('provenance') or not annotations.get('frames'):
        raise ValueError('Human-reviewed provenance and annotated frames are required')
    wanted={}
    for fr in annotations['frames']:
        index=fr['frame_index']
        if not isinstance(index,int) or index<0 or index in wanted:
            raise ValueError('Frame indices must be distinct non-negative integers')
        for box,state in fr['gt']:
            if state not in a.STATES or len(box)!=4 or not all(__import__('math').isfinite(v) for v in box) or box[2]<=box[0] or box[3]<=box[1]:
                raise ValueError('Invalid human annotation')
        wanted[index]=fr['gt']
    cap=cv2.VideoCapture(str(args.video))
    if not cap.isOpened(): raise ValueError('Video cannot be opened')
    engine=Hybrid(); records={m:[] for m in ('vn','y26','union')}
    index=0
    try:
        while index<=max(wanted):
            ok,im=cap.read()
            if not ok: break
            if index in wanted:
                vn,coco,dt=engine.detect(im)
                for mode,boxes,cost in [('vn',vn,dt[0]),('y26',coco,dt[1]),('union',vn+coco,sum(dt))]:
                    start=time.perf_counter(); predictions=engine.classify(im,boxes)
                    records[mode].append({'gt':wanted[index],'tags':[[s] for _,s in wanted[index]],
                        'predictions':predictions,'frame_index':index,
                        'latency_ms':cost+(time.perf_counter()-start)*1000})
            index+=1
    finally: cap.release()
    if len(records['vn'])!=len(wanted): raise ValueError('Video ended before every labeled frame could be read')
    report={'video_sha256':hashlib.file_digest(args.video.open('rb'),'sha256').hexdigest(),
        'labels_sha256':hashlib.file_digest(args.labels.open('rb'),'sha256').hexdigest(),
        'provenance':annotations['provenance'],'metrics':{m:summarize(rows) for m,rows in records.items()},
        'camera_mp4_stale_result_rate':None,'scope':'offline sequential decoded labeled frames; not live playback',
        'predictions':records}
    output=Path('experiments/traffic-lights-6.5.1/output/video-metrics.json')
    output.write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(output)


if __name__=='__main__': main()
