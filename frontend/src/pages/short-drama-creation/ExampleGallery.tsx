import { App, Modal } from 'antd';
import { useState } from 'react';
import { type Example, examples } from './examples';
import FlowIcon from './FlowIcon';

const genres = ['全部', ...new Set(examples.map((item) => item.genre))];

export default function ExampleGallery({
  selected,
  select,
  apply,
  hasDraft,
}: {
  selected?: Example;
  select: (item?: Example) => void;
  apply: (item: Example) => void;
  hasDraft: boolean;
}) {
  const { modal } = App.useApp();
  const [genre, setGenre] = useState('全部');
  const [offset, setOffset] = useState(0);
  const [liked, setLiked] = useState<string[]>([]);
  const items =
    genre === '全部'
      ? examples
      : examples.filter((item) => item.genre === genre);
  const useExample = () => {
    if (!selected) return;
    const fill = () => {
      select();
      apply(selected);
    };
    if (!hasDraft) return fill();
    modal.confirm({
      title: '替换当前草稿？',
      content: '当前标题和正文将被替换。',
      okText: '确认替换',
      cancelText: '保留当前草稿',
      onOk: fill,
    });
  };
  return (
    <section className="gallery" aria-label="灵感广场">
      <header className="gallery-head">
        <h2>灵感广场</h2>
        <fieldset className="filters" aria-label="题材筛选">
          {genres.map((type) => (
            <button
              type="button"
              key={type}
              aria-pressed={type === genre}
              onClick={() => {
                setGenre(type);
                setOffset(0);
              }}
            >
              {type}
            </button>
          ))}
        </fieldset>
        {items.length > 4 && (
          <button
            type="button"
            className="cycle"
            onClick={() => setOffset((offset + 4) % items.length)}
          >
            <FlowIcon name="shuffle" />
            换一批
          </button>
        )}
      </header>
      <div className="posters">
        {items.slice(offset, offset + 4).map((item) => {
          const { name } = item;
          const favorite = liked.includes(name);
          return (
            <article className="poster" key={name}>
              <button
                type="button"
                className="cover"
                aria-label={`预览${name}`}
                onClick={() => select(item)}
              >
                <img src={item.image} alt="" />
                <span className="genre">{item.genre}</span>
                <span className="read">
                  <FlowIcon name="book" />
                  剧本预览
                </span>
              </button>
              <div className="card-meta">
                <button type="button" onClick={() => select(item)}>
                  {name}
                </button>
                <button
                  type="button"
                  className="fav"
                  aria-label={`喜欢${name}`}
                  aria-pressed={favorite}
                  onClick={() =>
                    setLiked(
                      favorite
                        ? liked.filter((t) => t !== name)
                        : [...liked, name],
                    )
                  }
                >
                  <FlowIcon name="heart" />
                  {item.likes + Number(favorite)}
                </button>
              </div>
              <p>{item.style}</p>
            </article>
          );
        })}
      </div>
      <Modal
        title={selected?.name}
        open={!!selected}
        onCancel={() => select()}
        okText="使用此剧本"
        cancelText="关闭"
        onOk={useExample}
      >
        {selected && (
          <>
            <img src={selected.image} alt="" className="story-preview" />
            <p>
              {selected.genre}　·　{selected.style}
            </p>
            <pre className="story-excerpt">{selected.text}</pre>
          </>
        )}
      </Modal>
    </section>
  );
}
