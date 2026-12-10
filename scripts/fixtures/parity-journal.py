"""Synthetic-only repeatable dataset for real dev APIs and encrypted Android fixtures.
Never accepts a production database: the containing scratch directory must carry our marker.
This provisions data only. All acceptance interactions use the actual client UI.
"""
import argparse
import base64
import hashlib
import json
import sqlite3
from datetime import datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

ZONE = ZoneInfo('Asia/Taipei')
MARKER = 'pocketlog-synthetic-parity-v1'

def day_start(day):
    return int(datetime.combine(day, datetime.min.time(), ZONE).timestamp() * 1000) + 4 * 3600000

TARGET_END_MINUTES = 240 + 12 * 17 + 12  # d0-c12 ends at 11:36 after the 04:00 journal start.

def anchored_day(now_ms, ttl_ms=24 * 3600000):
    """Latest journal day whose target card has ended and is still inside the replay TTL.

    Dates shift by whole days only, so every time of day, the 04:00 boundary and the
    content hash rule stay identical; only the calendar anchor follows the real clock."""
    now = datetime.fromtimestamp(now_ms / 1000, ZONE)
    day = (now - timedelta(hours=4)).date()
    while day_start(day) + TARGET_END_MINUTES * 60000 > now_ms:
        day -= timedelta(days=1)
    if day_start(day) + TARGET_END_MINUTES * 60000 < now_ms - ttl_ms:
        raise ValueError('No anchor keeps the target inside the replay TTL')
    return day

def generate(day, image):
    cards = []
    for delta, count in [(0, 24), (-1, 3), (-2, 12), (-3, 8), (-5, 5)]:
        for i in range(count):
            at = day_start(day + timedelta(days=delta)) + (240 + i * 17) * 60000
            title = ['整理花園改造提案與採買清單', '研究台灣原生植物與排水設計', '午間散步，整理今天的思緒', '與夥伴核對工作安排'][i % 4]
            if i == 12:
                title = '核對出貨清單與下週排程'
            cards.append(dict(id=f'd{delta}-c{i}', app='org.example.notes', title=title,
                              summary='先比較兩份合成清單的品項、數量和交期，再記下待確認的變更。這是可公開的測試資料，沒有真實日誌。' + ('長內容測試：保留原文，回到卡片後繼續閱讀。' * 15 if i == 12 else ''),
                              category=['work', 'learning', 'rest', 'communication'][i % 4],
                              start_ms=at, end_ms=at + 12 * 60000,
                              source='user' if i == 12 else 'ai', screen_derived=True,
                              replay_linked=i == 12 and delta == 0, capture_gaps=[]))
    # Explicitly observed clips on both sides of the 04:00 journal boundary.
    at = day_start(day) - 5 * 60000
    cards.append(dict(id='boundary-0400', app='org.example.notes', title='合成跨日界核對',
                      summary='已觀察的 03:55–04:05 活動，不填補其他空檔。', category='work',
                      start_ms=at, end_ms=at + 10 * 60000, source='user', screen_derived=True,
                      replay_linked=False, capture_gaps=[]))
    target = next(c for c in cards if c['id'] == 'd0-c12')
    frames = [dict(id=f'shot{i}', app=target['app'], at_ms=target['start_ms'] + i * 10000,
                   screenshot=dict(format='jpeg', base64=base64.b64encode(image.read_bytes()).decode())) for i in range(12)]
    payload = dict(schema=MARKER, day=str(day), zone='Asia/Taipei', cards=cards, frames=frames)
    payload['hash'] = hashlib.sha256(json.dumps(payload, sort_keys=True, ensure_ascii=False, separators=(',', ':')).encode()).hexdigest()
    return payload

def seed(db_path, payload):
    if (db_path.parent / MARKER).read_text().strip() != MARKER or db_path.name != 'synthetic.sqlite3':
        raise ValueError('Refusing a database without the explicit synthetic scratch marker')
    db = sqlite3.connect(db_path)
    for table in ['activities', 'screen_cards', 'notes', 'image_replay']:
        if db.execute(f'SELECT COUNT(*) FROM {table}').fetchone()[0]:
            raise ValueError('Only a newly migrated, empty synthetic database can be seeded')
    for c in payload['cards']:
        category = json.dumps(c['category'])
        db.execute('INSERT INTO activities VALUES(?,?,?,?,?)', ('raw-' + c['id'], c['start_ms'], c['end_ms'], c['app'], category))
        db.execute('INSERT INTO screen_cards VALUES(?,?,?,?,?,?,NULL,0)', (c['id'], c['start_ms'], c['start_ms'], c['end_ms'], c['app'], category))
        db.execute('INSERT INTO notes VALUES(?,?,?,?,?)', (c['id'], c['title'], c['summary'], category, 1 if c['source'] == 'user' else 2))
        if c['replay_linked']:
            db.execute('INSERT INTO screen_card_replay_scope VALUES(?)', (c['id'],))
    for frame in payload['frames']:
        db.execute('INSERT INTO image_replay(id,at_ms,app,jpeg,validated,image_format) VALUES(?,?,?,?,1,?)', (frame['id'], frame['at_ms'], frame['app'], frame['screenshot']['base64'], 'jpeg'))
        db.execute('INSERT INTO screen_card_replay VALUES(?,?)', ('d0-c12', frame['id']))
    db.commit()
    db.close()

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--day', default='2026-12-09',
                        help="YYYY-MM-DD, or 'auto' for the latest day whose target replay is still inside the 24h TTL")
    parser.add_argument('--image', required=True, type=Path)
    parser.add_argument('--output', required=True, type=Path)
    parser.add_argument('--database', type=Path)
    args = parser.parse_args()
    day = anchored_day(int(datetime.now(ZONE).timestamp() * 1000)) if args.day == 'auto' else datetime.strptime(args.day, '%Y-%m-%d').date()
    payload = generate(day, args.image)
    args.output.write_text(json.dumps(payload, ensure_ascii=False))
    if args.database:
        seed(args.database, payload)
    print(json.dumps(dict(hash=payload['hash'], day=payload['day'], cards=len(payload['cards']), frames=len(payload['frames']))))
