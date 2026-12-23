import json
import tempfile
import unittest
from pathlib import Path

from branding import request, extract, write_once, space_request


class SpaceMapTests(unittest.TestCase):
    def test_native_map_is_independent(self):
        with tempfile.TemporaryDirectory() as temp:
            space = Path(temp)
            def read(label, key='a'):
                return space_request(space, key*64, dict(spaceCategory=label, action='read'))
            root = read('General')['root']
            self.assertFalse(list(space.iterdir()))
            space_request(space, 'a'*64, dict(spaceCategory='General', action='child',
                          node=root, title='Ideas', revision=0))
            self.assertEqual(read('General')['concepts'][0]['title'], 'Ideas')
            self.assertEqual(read('General', 'b')['concepts'], [])
            self.assertEqual(read('Other')['concepts'], [])
            self.assertFalse((space/'CategoryMaps').exists())



class BrandingTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        self.source = {
            '__SYSTEM_CATEGORIES__': {
                'b':dict(id='b',name='Branding',parent_id=None),
                'child':dict(id='child',name='Names',parent_id='b'),
                'other':dict(id='other',name='Other',parent_id=None)
            },
            '__SYSTEM_TASKS__': [
                dict(id='one',category_id='child',type='note',images=[dict(data_url='data:image/png;base64,YQ==')]),
                dict(id='two',category_id='other',type='note',images=[])
            ],
            '__SYSTEM_CONCEPT_NODES__': [
                dict(id='concept',category_id='b',linked_note_ids=[],primary_note_id='one')
            ]
        }
        self.original=extract(self.source)
        self.path=self.folder/'00000000.json'
        write_once(self.path,json.dumps(self.original).encode())

    def test_global_links_keep_only_imported_notes(self):
        for key in ('__SYSTEM_GLOBAL_FLOW_LINKED_NOTE_IDS__','__SYSTEM_GLOBAL_QUICK_TEXT_LINKED_NOTE_IDS__'):
            self.source[key] = ['two','one']
            self.assertEqual(extract(self.source)[key],['one'])

    def test_note_task_is_updated_in_place(self):
        doc = json.loads(self.path.read_bytes())
        note = doc['items'][0]
        note['note_tasks'] = [dict(id='nested',title='x'*470,done=False)]
        doc['revision'] = 1
        write_once(self.folder/'00000001.json', json.dumps(doc).encode())
        op = dict(action='task',node='b',revision=1,id='nested',title='x'*470,comment='',done=True)
        with self.assertRaises(ValueError):
            request(self.folder, dict(op,noteId='wrong'))
        saved = request(self.folder, dict(op,noteId=note['id']))
        note['note_tasks'][0]['done'] = True
        self.assertEqual(saved,dict(doc,revision=2))

    def test_general_migration_keeps_source_and_redirects_both_routes(self):
        from branding import migrate_general, general_folder, map_folder
        key = 'a'*64
        source = map_folder(self.folder, key, 'General')
        write_once(source/'00000000.json', self.path.read_bytes())
        self.assertEqual(general_folder(self.folder, key), source)
        saved = migrate_general(self.folder, key)
        self.assertEqual(saved, dict(self.original, mergedGeneral=True))
        self.assertEqual(space_request(self.folder, key, dict(spaceCategory='General', action='read')), saved)
        self.assertEqual(request(general_folder(self.folder, key), dict(action='read')), saved)
        self.assertEqual((source/'00000000.json').read_bytes(), self.path.read_bytes())
        with self.assertRaises(ValueError):
            migrate_general(self.folder, key)

    def test_link_without_copying_or_overwriting(self):
        op = dict(action='link_note', node='b', source='space', id='one',
                  title='My note', create=True, revision=0)
        doc = request(self.folder, op)
        self.assertEqual(doc['items'], self.original['items'])
        self.assertEqual(doc['concepts'][-1]['space_note_ids'], ['one'])
        self.assertEqual(doc['concepts'][0]['primary_note_id'], 'one')
        with self.assertRaises(ValueError):
            request(self.folder, dict(op, revision=1))
        doc = request(self.folder, dict(op, revision=1, node='concept', create=False, id='two'))
        self.assertEqual(doc['concepts'][0]['space_note_ids'], ['two'])
        self.assertEqual(len(doc['concepts']), 2)

    def test_map_note_keeps_its_original_content(self):
        doc = request(self.folder, dict(action='note', node='b', revision=0, title='Idea', comment='Text'))
        note = doc['items'][-1]
        updated = request(self.folder, dict(action='link_note', node='concept', revision=1,
                          source='data', id=note['id'], create=False))
        self.assertEqual(updated['items'], doc['items'])
        self.assertEqual(updated['concepts'][0]['linked_note_ids'], [note['id']])

    def test_only_owned_records_and_shared_note_once(self):
        self.assertEqual([n['id'] for n in self.original['items']],['one'])
        self.assertEqual(len(self.original['categories']),2)
        self.assertEqual(self.original['concepts'][0]['primary_note_id'],'one')
        self.assertIsNone(request(self.folder/'other',dict(action='read')))

    def test_no_missing_references(self):
        self.source['__SYSTEM_TASKS__'].clear()
        with self.assertRaises(ValueError):
            extract(self.source)

    def test_edit_retains_attachment_and_prevents_conflicting_writes(self):
        fields=dict(action='note',node='concept',revision=0,id='one',title='Updated',comment='text')
        edited=request(self.folder,fields)
        self.assertEqual(edited['items'][0]['images'],self.original['items'][0]['images'])
        with self.assertRaises(ValueError):
            request(self.folder,dict(fields,title='Conflict'))
        with self.assertRaises(FileExistsError):
            write_once(self.path,b'')
        self.assertEqual(json.loads(self.path.read_bytes()),self.original)
        self.assertEqual(request(self.folder,dict(action='read')),edited)

    def test_multiple_notes_links_tasks_and_layout(self):
        for i,fields in enumerate([
            dict(action='note',title='Second',comment='two'),
            dict(action='link',title='Docs',url='https://example.org/'),
            dict(action='bind',id='task'),
            dict(action='move',x=13,y=-27),
            dict(action='child',title='New concept')
        ]):
            latest=request(self.folder,dict(node='concept',revision=i,**fields))
        self.assertEqual(latest['concepts'][0]['linked_note_ids'],[latest['items'][1]['id']])
        self.assertEqual(latest['bindings']['task'],'concept')
        self.assertEqual(latest['links'][0]['node'],'concept')
        self.assertEqual(latest['concepts'][0]['layout'],dict(x=13,y=-27))
        self.assertEqual(latest['concepts'][1]['parent_id'],'concept')
        self.assertEqual(len(list(self.folder.glob('*.json'))),6)

    def test_unsafe_link_blocked(self):
        with self.assertRaises(ValueError):
            request(self.folder,dict(action='link',node='b',revision=0,title='Test',url='file:///test'))
    def test_group_preserves_original_tree_and_tags(self):
        ids=['concept','child']
        tagged=request(self.folder,dict(action='tag',node='concept',revision=0,ids=ids,title='Team'))
        self.assertEqual(tagged['items'][0]['tags'],['Team'])
        grouped=request(self.folder,dict(action='group',node='concept',revision=1,ids=ids,title='Group'))
        group=grouped['concepts'][-1]
        self.assertEqual(group['parent_id'],'b')
        self.assertEqual(grouped['categories'][1]['parent_id'],'b')
        self.assertEqual(grouped['categories'][1]['map_parent'],group['id'])
        self.assertEqual(grouped['concepts'][0]['map_parent'],group['id'])
        self.assertEqual(grouped['items'],tagged['items'])
        moved=request(self.folder,dict(action='move_many',node='concept',revision=2,ids=ids,
            positions=dict(concept=dict(x=10,y=11),child=dict(x=20,y=21))))
        self.assertEqual(moved['categories'][1]['layout']['x'],20)
        self.assertEqual(moved['concepts'][0]['layout']['x'],10)

    def test_archive_restore_and_add_category_under_concept(self):
        doc=request(self.folder,dict(action='child',kind='category',title='Sub',node='concept',revision=0))
        self.assertEqual(doc['categories'][-1]['parent_id'],'concept')
        for revision,action in enumerate(['archive','restore'],1):
            result=request(self.folder,dict(action=action,node='concept',revision=revision,ids=['concept']))
            self.assertEqual(result['concepts'][0]['archived'],action=='archive')
            self.assertEqual(result['items'],self.original['items'])
            self.assertEqual(result['categories'],doc['categories'])
        with self.assertRaises(ValueError):
            request(self.folder,dict(action='archive',node='b',revision=3,ids=['b']))
    def test_existing_labels_are_discovered_and_can_be_unassigned(self):
        tagged=request(self.folder,dict(action='tag',node='concept',revision=0,ids=['concept'],title='Marca'))
        tagged.pop('tags')
        write_once(self.folder/'00000002.json',json.dumps(dict(tagged,revision=2)).encode())
        result=request(self.folder,dict(action='tag_apply',node='concept',revision=2,ids=['concept'],add=[],remove=['marca']))
        self.assertEqual(result['tags'],['Marca'])
        self.assertEqual(result['items'][0]['tags'],[])
        self.assertEqual(result['concepts'][0]['tags'],[])
        self.assertEqual(result['items'][0]['images'],self.original['items'][0]['images'])

    def test_catalog_and_partial_selection(self):
        def change(action,revision,**fields):
            return request(self.folder,dict(action='tag_'+action,revision=revision,node='concept',**fields))
        change('create',0,title='  In   progress ')
        with self.assertRaises(ValueError):
            change('create',1,title='IN progress')
        change('create',1,title='Keep')
        change('apply',2,ids=['concept','child'],add=['In progress','Keep'],remove=[])
        partial=change('apply',3,ids=['child'],add=[],remove=['keep'])
        self.assertEqual(partial['items'][0]['tags'],['In progress','Keep'])
        self.assertEqual(partial['categories'][1]['tags'],['In progress'])
        deleted=change('delete',4,title='In progress')
        self.assertEqual(deleted['tags'],['Keep'])
        self.assertEqual(deleted['items'][0]['tags'],['Keep'])
        self.assertEqual(deleted['categories'][1]['tags'],[])
        self.assertEqual(deleted['concepts'][0]['tags'],['Keep'])
        with self.assertRaises(ValueError):
            change('apply',5,ids=['concept'],add=['Invalid'],remove=['Keep'])
        self.assertEqual(request(self.folder,dict(action='read')),deleted)

    def test_distinct_maps_and_exact_root(self):
        from branding import map_folder
        key='a'*64
        self.source['__SYSTEM_CATEGORIES__']['gym']=dict(id='gym',name='GYM',parent_id=None)
        self.source['__SYSTEM_CATEGORIES__']['nested']=dict(id='nested',name='Gym',parent_id='other')
        result=extract(self.source,'GYM')
        self.assertEqual(result['root'],'gym')
        self.assertEqual(len(result['categories']),1)
        paths={map_folder(self.folder,key,n) for n in ('Carro','GYM','General','Taxes','Branding')}
        self.assertEqual(len(paths),5)
        self.assertIn(self.folder/'Branding'/key,paths)
        with self.assertRaises(ValueError):
            map_folder(self.folder,key,'../General')
        with self.assertRaises(ValueError):
            map_folder(self.folder,key,'Gym')

    def test_general_task_edit_keeps_history_and_notes(self):
        task=dict(id='t',category_id='b',type='task',title='Title',comment='Content',done=False,images=[])
        data=dict(self.original,items=[*self.original['items'],task],revision=1)
        write_once(self.folder/'00000001.json',json.dumps(data).encode())
        updated=request(self.folder,dict(action='task',node='b',revision=1,id='t',title='Title',comment='Content',done=True))
        self.assertEqual(updated['items'][0],self.original['items'][0])
        self.assertEqual(updated['items'][1],dict(task,done=True))
        self.assertEqual(json.loads((self.folder/'00000001.json').read_bytes()),data)
        with self.assertRaises(ValueError):
            request(self.folder,dict(action='task',node='b',revision=2,id='one',title='Title',comment='Content',done=True))

    def test_archive_badge_stays_relative_to_parent(self):
        archived = request(self.folder,dict(action='archive',node='concept',revision=0,ids=['concept']))
        offset = dict(x=72,y=-90)
        request(self.folder,dict(action='move_archive',node='b',revision=1,**offset))
        moved = request(self.folder,dict(action='move',node='b',revision=2,x=30,y=90))
        self.assertEqual(moved['categories'][0]['archive_offset'],offset)
        self.assertEqual(moved['concepts'],archived['concepts'])
        restored = request(self.folder,dict(action='restore',node='b',revision=3,ids=['concept']))
        self.assertFalse(restored['concepts'][0]['archived'])
        self.assertEqual(restored['items'],self.original['items'])
