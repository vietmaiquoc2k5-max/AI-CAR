import csv,json,hashlib
from pathlib import Path
root=Path('experiments/vtsr-android-5.4')
classes={int(r['ID']):{'en':r['classes-en'].strip(),'vi':r['classes-vn'].strip()} for r in csv.DictReader((root/'classid.csv').open(encoding='utf-8-sig'))}
old=json.loads((root/'dataset_manifest.json').read_text(encoding='utf-8'))
targets={2:'speed_40',39:'speed_50',12:'speed_60',41:'speed_80',0:'P-102',64:'STOP'}
items=[]
for record in old['test_images']:
    if record.get('status')=='UNAVAILABLE_IN_TEST_SPLIT': items.append(record); continue
    image=root/'dataset_images'/record['image']
    rows=record['ground_truth_yolo']
    record['ground_truth']=[{'dataset_class_id':row[0],'class_en':classes[row[0]]['en'],'class_vi':classes[row[0]]['vi'],'xywh_normalized':row[1:]} for row in rows]
    record['target_instances']=[x for x in record['ground_truth'] if x['dataset_class_id'] in targets]
    record['target_dataset_class_id']={'P-102':0,'STOP':64,'speed_40':2,'speed_50':39,'speed_60':12,'speed_80':41,'NO_SIGN':-1}[record['case']]
    record['model_expected']={'P-102':'P-102','STOP':'UNSUPPORTED','speed_40':'P-127_GENERIC_ONLY','speed_50':'P-127_GENERIC_ONLY','speed_60':'P-127_GENERIC_ONLY','speed_80':'P-127_GENERIC_ONLY','NO_SIGN':'NO_DETECTION'}[record['case']]
    record['sha256']=hashlib.sha256(image.read_bytes()).hexdigest()
    items.append(record)
report={'dataset':'star092304/Traffic-sign-detection-VietNam','dataset_license':'CC BY 4.0','dataset_card_url':'https://huggingface.co/datasets/star092304/Traffic-sign-detection-VietNam','archive_url':old.get('source_archive',old.get('archive_url')),'archive_bytes':old['archive_bytes'],'test_split_only':True,'selection_note':'One test-split image per target; classes are from dataset classid.csv, not inferred from model output. Negative is an empty YOLO label file.','target_to_model_contract':{'speed_40':'P-127 generic only; exact speed UNSUPPORTED','speed_50':'P-127 generic only; exact speed UNSUPPORTED','speed_60':'P-127 generic only; exact speed UNSUPPORTED','speed_80':'P-127 generic only; exact speed UNSUPPORTED','P-102':'P-102 supported','STOP':'UNSUPPORTED','NO_SIGN':'expect no detections'},'test_images':items}
(root/'dataset_manifest.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')

