"""Research classifier only. Never issue a warning from legal inference."""
import json
from pathlib import Path
import re

RULES=json.loads(Path(__file__).with_name('speed_rules.json').read_text(encoding='utf-8'))


def resolve_speed(tags, context=None):
    c=context or {}
    result={'evidence':'unknown','kmh':None,'warning_eligible':False,'ruleset':RULES['ruleset_version']}
    direction=c.get('direction')
    if direction not in ('forward','backward'):
        return dict(result,reason='travel_direction_unresolved')
    qualified=[k for k in tags if k.startswith('maxspeed:') and k not in ('maxspeed:forward','maxspeed:backward','maxspeed:type','maxspeed:source')]
    if qualified:return dict(result,reason='conditional_vehicle_lane_or_other_qualified_limit_unresolved')
    value=tags.get('maxspeed:'+direction,tags.get('maxspeed'))
    if value is not None:
        if not re.fullmatch(r'\d+(?:\.\d+)?',value):return dict(result,reason='unsupported_speed_value')
        speed=float(value)
        if not 0<speed<=120:return dict(result,reason='out_of_supported_range')
        return dict(result,evidence='direct_mapped',kmh=speed,reason='explicit_osm_tag_not_field_verified')
    if c.get('country_code_verified')!='VN' or not c.get('vehicle_verified') or not c.get('non_expressway_verified') or not c.get('no_applicable_speed_sign_verified'):
        return dict(result,reason='missing_verified_legal_context')
    kind=c.get('vehicle_class')
    if kind in RULES['article_7']:
        return dict(result,evidence='inferred',kmh=RULES['article_7'][kind],reason='article_7_no_warning')
    if kind in RULES['article_8']:
        if not c.get('permitted_operating_area_and_time_verified'):return dict(result,reason='special_vehicle_operating_scope_unknown')
        return dict(result,evidence='inferred',kmh=RULES['article_8'][kind],reason='article_8_no_warning')
    allowed=RULES['article_6']['outside_built_up']
    if kind not in allowed:return dict(result,reason='vehicle_class_unresolved')
    if not c.get('built_up_signed_boundary_verified') or not c.get('layout_verified'):
        return dict(result,reason='built_up_or_layout_unverified')
    layout=c.get('layout')
    if layout not in RULES['article_6']['layouts'] or not isinstance(c.get('built_up'),bool):
        return dict(result,reason='built_up_or_layout_unresolved')
    idx=RULES['article_6']['layouts'].index(layout)
    values=RULES['article_6']['built_up'] if c['built_up'] else allowed[kind]
    return dict(result,evidence='inferred',kmh=values[idx],reason='article_6_no_warning')
