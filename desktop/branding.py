"""Local category maps. Immutable source snapshots and per-account revisions."""
import base64
import hashlib
import json
import os
import re
import uuid
from pathlib import Path
from urllib.parse import urlsplit


MAP_NAMES = ('Branding', 'Carro', 'GYM', 'Taxes', 'General', 'YT', 'AI')


def map_folder(space, key, name):
    if name not in MAP_NAMES or not re.fullmatch('[0-9a-f]{64}', key):
        raise ValueError('Unknown map or profile.')
    if name == 'Branding':
        return space/'Branding'/key
    return space/'CategoryMaps'/key/name


def extract(data, name='Branding'):
    categories = data['__SYSTEM_CATEGORIES__']
    root, = [k for k, c in categories.items() if c['name'] == name and not c['parent_id']]
    ids = {root}
    while True:
        children = {k for k, c in categories.items() if c['parent_id'] in ids}
        if children <= ids:
            break
        ids.update(children)
    concepts = [c for c in data['__SYSTEM_CONCEPT_NODES__'] if c['category_id'] in ids]
    refs = {n for c in concepts for n in [c.get('primary_note_id'), *c['linked_note_ids']] if n}
    items = [n for n in data['__SYSTEM_TASKS__'] if n['category_id'] in ids or n['id'] in refs]
    if not refs <= {n['id'] for n in items}:
        raise ValueError('Unresolved note reference')
    category_rows = [v for k,v in categories.items() if k in ids]
    links = [link for row in category_rows + items for link in row.get('links', [])]
    for n in items + links:
        for image in n.get('images', []):
            if not base64.b64decode(image['data_url'].split(',', 1)[1], validate=True):
                raise ValueError('Invalid image')
    result = dict(root=root, categories=category_rows,
                concepts=concepts, items=items, revision=0, bindings={}, links=[])
    note_ids = {item['id'] for item in items if item['type']=='note'}
    for group in ('FLOW','QUICK_TEXT'):
        key = '__SYSTEM_GLOBAL_'+group+'_LINKED_NOTE_IDS__'
        linked = [i for i in data.get(key, []) if i in note_ids]
        if linked:
            result[key] = linked
    return result


def write_once(path, raw):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(uuid.uuid4().hex + '.tmp')
    try:
        with tmp.open('xb') as f:
            f.write(raw)
            f.flush()
            os.fsync(f.fileno())
        if tmp.read_bytes() != raw:
            raise IOError('Snapshot verification failed')
        # Windows rename and POSIX link both refuse an existing destination.
        if os.name == 'nt':
            os.rename(tmp, path)
        else:
            os.link(tmp, path)
    finally:
        tmp.unlink(missing_ok=True)


def migrate(source, space, name='Branding'):
    config = json.loads((space/'backup-settings.json').read_bytes())
    key = config['active']
    if not re.fullmatch('[0-9a-f]{64}', key) or key not in config['accounts']:
        raise ValueError('Unknown profile')
    backup = max((space/'Backups'/key).glob('*.json'), key=lambda f:f.stat().st_mtime)
    saved = backup.read_bytes()
    envelope = json.loads(saved)
    encoded = json.dumps(envelope['payload'], ensure_ascii=False, sort_keys=True, separators=(',', ':')).encode()
    if hashlib.sha256(encoded).hexdigest() != envelope['sha256'] or hashlib.sha256(envelope['payload']['uid'].encode()).hexdigest() != key:
        raise ValueError('Invalid Space backup')
    raw = source.read_bytes()
    result = extract(json.loads(raw), name)
    folder = map_folder(space, key, name)
    target = folder/'00000000.json'
    if target.exists():
        if json.loads(target.read_bytes()) != result:
            raise ValueError('Already imported. Source changed. No overwrite allowed.')
        return result
    for kind, content in [('data',raw), ('space',saved)]:
        path = space/'MigrationSafety'/key/(kind+'-'+hashlib.sha256(content).hexdigest()+'.json')
        if not path.exists():
            write_once(path, content)
        if path.read_bytes() != content:
            raise IOError('Backup verification failed')
    if source.read_bytes() != raw:
        raise ValueError('Source changed during import')
    write_once(target, json.dumps(result,ensure_ascii=False).encode())
    if json.loads(target.read_bytes()) != result:
        raise IOError('Import verification failed')
    return result


def general_folder(space, key):
    source = map_folder(space, key, 'General')
    destination = space/'SpaceMaps'/key/hashlib.sha256(b'General').hexdigest()
    return destination if (destination/'00000000.json').exists() else source


def migrate_general(space, key):
    source = map_folder(space, key, 'General')
    destination = space/'SpaceMaps'/key/hashlib.sha256(b'General').hexdigest()
    if destination.exists():
        raise ValueError('General already has a map. No changes made.')
    doc = request(source, {'action':'read'})
    if not doc or doc['revision'] != 0:
        raise ValueError('Source changed. Review before migrating.')
    raw = (source/'00000000.json').read_bytes()
    if json.loads(raw) != doc:
        raise ValueError('Source mismatch.')
    write_once(space/'MergeBackups'/key/'General-Data-original.json', raw)
    doc['mergedGeneral'] = True
    write_once(destination/'00000000.json', json.dumps(doc, ensure_ascii=False).encode())
    saved = request(destination, {'action':'read'})
    if saved != doc or request(source, {'action':'read'}) != json.loads(raw):
        raise ValueError('Review source and destination revisions.')
    return saved


def space_request(space, key, data):
    label = data['spaceCategory']
    if not isinstance(label, str) or not label.strip() or not re.fullmatch('[0-9a-f]{64}', key):
        raise ValueError('Invalid category or profile.')
    root = hashlib.sha256(label.encode()).hexdigest()
    folder = space/'SpaceMaps'/key/root
    initial = dict(root=root, categories=[dict(id=root, name=label, parent_id=None, links=[])],
                   concepts=[], items=[], revision=0, bindings={}, links=[])
    return request(folder, data, initial)


def request(folder, data, initial=None):
    latest = max(folder.glob('[0-9]'*8+'.json'), default=None)
    doc = json.loads(latest.read_bytes()) if latest else initial
    if doc is None:
        return None
    action = data['action']
    if action == 'read':
        return doc
    if data['revision'] != doc['revision']:
        raise ValueError('Branding changed in another window. Reload before saving.')
    node = data['node']
    nodes = {v['id']:v for v in doc['categories']+doc['concepts']}
    if node not in nodes:
        raise ValueError('Unknown node')
    def field(key, limit=200):
        val = data.get(key)
        if not isinstance(val,str) or not val.strip() or len(val)>limit:
            raise ValueError('Invalid '+key)
        return val.strip()
    new = uuid.uuid4().hex
    category = nodes[node].get('category_id',node)
    def selection():
        ids = data['ids']
        if not isinstance(ids, list) or not ids or not set(ids) <= nodes.keys() - {doc['root']}:
            raise ValueError('Select one or more child nodes.')
        return [nodes[i] for i in dict.fromkeys(ids)]

    def parent(n):
        return n.get('map_parent') or n.get('parent_id') or n.get('category_id')

    if action in ('archive', 'restore'):
        for n in selection():
            n['archived'] = action == 'archive'
    elif action in ('tag', 'tag_create', 'tag_delete', 'tag_apply'):
        def label(value):
            if not isinstance(value, str) or not value.strip():
                raise ValueError('Enter a tag name.')
            return ' '.join(value.split())

        # Discover labels saved before the catalog existed. Unassigning the
        # last use of a label must not remove it from the catalog.
        notes = [item for item in doc['items'] if item['type'] == 'note']
        records = [*nodes.values(), *notes]
        catalog = {}
        for record in [doc, *records]:
            for value in record.get('tags', []):
                name = label(value)
                catalog.setdefault(name.lower(), name)
        if action in ('tag_create', 'tag'):
            name = label(data['title'])
            if len(name) > 48:
                raise ValueError('Tag names may have up to 48 characters.')
            if action == 'tag_create' and name.lower() in catalog:
                raise ValueError('This tag already exists.')
            catalog.setdefault(name.lower(), name)
        if action == 'tag_delete':
            key = label(data['title']).lower()
            if key not in catalog:
                raise ValueError('Unknown tag.')
            del catalog[key]
            for record in records:
                if 'tags' in record:
                    record['tags'] = [t for t in record['tags'] if label(t).lower() != key]
        elif action != 'tag_create':
            add = [name] if action == 'tag' else data['add']
            remove = [] if action == 'tag' else data['remove']
            if not isinstance(add, list) or not isinstance(remove, list):
                raise ValueError('Invalid tag changes.')
            additions = dict.fromkeys(label(t).lower() for t in add)
            removals = {label(t).lower() for t in remove}
            if additions.keys() & removals or not (additions.keys() | removals) <= catalog.keys():
                raise ValueError('Invalid tag selection.')
            targets = selection()
            refs = {i for n in targets for i in [n.get('primary_note_id'), *n.get('linked_note_ids', [])] if i}
            targets.extend(note for note in notes if note['id'] in refs)
            for record in targets:
                tags = [t for t in record.get('tags', []) if label(t).lower() not in removals]
                existing = {label(t).lower() for t in tags}
                tags.extend(catalog[key] for key in additions if key not in existing)
                if len(tags) > 30 and len(tags) > len(record.get('tags', [])):
                    raise ValueError('A selection would exceed 30 tags. Remove a tag first.')
                record['tags'] = tags
        doc['tags'] = list(catalog.values())
    elif action == 'group':
        # Keep category ownership and the original tree intact. Only move
        # the outermost members so selecting a branch preserves its shape.
        members = selection()
        def ancestors(n):
            while parent(n):
                n = nodes[parent(n)]
                yield n['id']
        roots = [n for n in members if not set(ancestors(n)).intersection(data['ids'])]
        paths = [list(ancestors(n)) for n in roots]
        common = next(i for i in paths[0] if all(i in path for path in paths))
        doc['concepts'].append(dict(id=new, title=field('title'), is_group=True,
            category_id=nodes[common].get('category_id',common), parent_id=common, linked_note_ids=[]))
        for n in roots:
            n['map_parent'] = new
            n.pop('layout', None)
    elif action == 'bind':
        doc['bindings'][field('id')] = node
    elif action == 'link':
        url = field('url',4096)
        parts = urlsplit(url)
        if parts.scheme not in ('http','https') or not parts.hostname:
            raise ValueError('Enter an HTTP or HTTPS URL.')
        doc['links'].append(dict(id=new,node=node,title=field('title'),url=url))
    elif action == 'task':
        if 'noteId' in data:
            note = next((n for n in doc['items'] if n['type']=='note' and n['id']==data['noteId']), None)
            candidates = note.get('note_tasks', []) if note else []
        else:
            candidates = (n for n in doc['items'] if n['type']=='task')
        task = next((n for n in candidates if n['id']==data.get('id')), None)
        if not task or not isinstance(data['done'],bool) or not isinstance(data['comment'],str):
            raise ValueError('Invalid task.')
        task.update(title=field('title',10000),done=data['done'])
        if data['comment'] or 'comment' in task or 'noteId' not in data:
            task['comment'] = data['comment']
    elif action == 'note':
        note = next((n for n in doc['items'] if n['type']=='note' and n['id']==data.get('id')),None)
        if data.get('id') and not note:
            raise ValueError('Unknown note')
        if not note:
            note = dict(id=new,type='note',category_id=category,images=[],documents=[],links=[])
            doc['items'].append(note)
            if node!=category:
                nodes[node]['linked_note_ids'].append(new)
        note.update(title=field('title'),comment=str(data['comment']))
    elif action == 'link_note':
        source = data.get('source')
        if source not in ('space', 'data'):
            raise ValueError('Unknown note source.')
        note_id = field('id', 1500)
        key = 'space_note_ids' if source == 'space' else 'linked_note_ids'
        if source == 'data' and not any(item['id'] == note_id and item['type'] == 'note'
                                        for item in doc['items']):
            raise ValueError('Unknown note.')
        if any(note_id in n.get(key, []) or (source == 'data' and n.get('primary_note_id') == note_id)
               for n in nodes.values()):
            raise ValueError('Note already linked.')
        if data.get('create'):
            target = dict(id=new, parent_id=None if node == category else node,
                          category_id=category, title=field('title', 300), linked_note_ids=[])
            doc['concepts'].append(target)
        elif node != category:
            target = nodes[node]
        else:
            raise ValueError('Select a concept or create a new one.')
        target.setdefault(key, []).append(note_id)
    elif action == 'child':
        if data.get('kind')=='category':
            doc['categories'].append(dict(id=new,parent_id=node,name=field('title'),links=[]))
        else:
            doc['concepts'].append(dict(id=new,parent_id=None if node==category else node,
                category_id=category,title=field('title'),linked_note_ids=[]))
    elif action == 'rename':
        nodes[node]['name' if category==node else 'title']=field('title')
    elif action == 'move_archive':
        nodes[node]['archive_offset'] = {k:round(float(data[k])) for k in ('x','y')}
    elif action == 'move_many':
        for n in selection():
            point = data['positions'][n['id']]
            n['layout'] = {k:round(float(point[k])) for k in ('x','y')}
    elif action == 'move':
        nodes[node]['layout']={k:round(float(data[k])) for k in ('x','y')}
    else:
        raise ValueError('Unknown operation')
    doc['revision']+=1
    write_once(folder/('%08d.json'%doc['revision']),json.dumps(doc,ensure_ascii=False).encode())
    return doc


if __name__=='__main__':
    import sys
    for name in sys.argv[2:] or ['Branding']:
        d=migrate(Path(sys.argv[1]), Path(os.environ['LOCALAPPDATA'])/'Clusiv Space', name)
        print(name,'verified categories, concepts, items, images:',len(d['categories']),len(d['concepts']),
              len(d['items']),sum(len(n['images']) for n in d['items']))
