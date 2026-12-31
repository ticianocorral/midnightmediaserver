"""Catálogo da TV numa resposta: gêneros, elenco, contagem de episódios vistos."""
import json

import pytest

from mediaserver import db

R = "/Media Server/Tv"
FILME = R + "/movies/Alien (1979)"
SERIE = R + "/tv/Chaves"
KIDS = R + "/kids/movies/Moana (2016)"


@pytest.fixture
def acervo(home):
    conn = db.get_db()
    pastas = [(FILME, "filme"), (SERIE, "serie"), (SERIE + "/Season 1", "temporada"), (KIDS, "filme")]
    for p, tipo in pastas:
        conn.execute("INSERT OR REPLACE INTO folders (path,name,parent,depth,mod_time,has_video,tipo)"
                     " VALUES (?,?,?,3,'2026-01-01',1,?)", (p, p.rsplit("/", 1)[1], p.rsplit("/", 1)[0], tipo))
    conn.execute("INSERT OR REPLACE INTO movie_meta (folder_path,title,year,plot,rating,votes,genres,"
                 "tagline,directors,writers,cast_list,extras,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,0)",
                 (FILME, "Alien", "1979", "No espaço...", "8.2", "1000", json.dumps(["Terror", "Ficção"]),
                  "Ninguém ouve", json.dumps(["Ridley Scott"]), json.dumps(["Dan O'Bannon"]),
                  json.dumps([{"name": "Sigourney Weaver", "role": "Ripley"}]),
                  json.dumps({"originaltitle": "Alien", "runtime": "117", "country": ["United Kingdom"]})))
    arquivos = [(FILME, "Alien.mp4", "video", 2_000_000_000), (FILME, "Alien.srt", "subtitle", 10),
                (FILME, "poster.jpg", "poster", 10), (SERIE + "/Season 1", "S01E01.mkv", "video", 1),
                (SERIE + "/Season 1", "S01E02.mkv", "video", 1), (KIDS, "Moana.mp4", "video", 1)]
    for pasta, nome, tipo, tam in arquivos:
        conn.execute("INSERT INTO files (folder_path,name,size,file_type) VALUES (?,?,?,?)", (pasta, nome, tam, tipo))
    conn.commit()
    conn.close()
    yield
    conn = db.get_db()
    for p, _ in pastas:
        conn.execute("DELETE FROM folders WHERE path=?", (p,))
        conn.execute("DELETE FROM files WHERE folder_path=?", (p,))
        conn.execute("DELETE FROM movie_meta WHERE folder_path=?", (p,))
    conn.execute("DELETE FROM watch_progress WHERE folder_path LIKE ?", (R + "/%",))
    conn.commit()
    conn.close()


def test_catalogo_traz_o_que_as_telas_da_tv_mostram(usuario, acervo):
    usuario.post("/api/watched", {"path": SERIE + "/Season 1/S01E01.mkv", "on": True})
    usuario.post("/api/progress", {"path": FILME, "position": 600, "duration": 7000})
    r = usuario.get("/api/tv/catalogo")
    assert r.status == 200, r.raw
    por = {i["path"]: i for i in r.json["itens"]}
    assert KIDS not in por                       # pasta kids fica fora dos outros perfis
    alien = por[FILME]
    assert alien["tipo"] == "filme" and alien["g"] == ["Terror", "Ficção"]
    assert alien["el"] == [["Sigourney Weaver", "Ripley"]] and alien["dir"] == ["Ridley Scott"]
    assert alien["m"] == "117" and alien["c"] == ["United Kingdom"]
    assert alien["leg"] is True and alien["arq"] == "MP4, 2,0 GB"
    assert alien["capa"] == FILME + "/poster.jpg"
    assert (alien["pos"], alien["dur"]) == (600, 7000)
    chaves = por[SERIE]
    assert (chaves["vistos"], chaves["total"], chaves["visto"]) == (1, 2, False)
    assert isinstance(r.json["colecoes"], list)


def test_perfil_infantil_so_ve_o_que_foi_marcado(infantil, acervo):
    por = {i["path"] for i in infantil.get("/api/tv/catalogo").json["itens"]}
    assert FILME not in por and SERIE not in por


def test_catalogo_pede_login(servidor):
    from conftest import Cliente
    assert Cliente(*servidor).get("/api/tv/catalogo").status == 401
