package voice.features.bookOverview.paging

/**
 * 追加式分页状态：只做「把新一页并进来」和「判断是否已经到底」，
 * 不发起请求、不持有页面的生命周期。
 *
 * 去重必须发生在写进状态之前：LazyColumn 的 key 一旦重复，Compose 会直接
 * 抛 IllegalArgumentException 崩溃，不能指望渲染层过滤。接口返回重复条目
 * （老源忽略 page、榜单数据有重复集）时，这里把重复项丢掉。
 */
internal data class PagedList<T>(
  val items: List<T> = emptyList(),
  /** 已并入的页数；0 表示还没加载过任何一页。 */
  val page: Int = 0,
  val endReached: Boolean = false,
) {

  val isStarted: Boolean get() = page > 0

  /**
   * 并入一页。[pageSize] 是该推荐位声明的每页条数：
   *
   * - `> 0`：源声明了精确页大小，返回条数少于它即到底；
   * - `<= 0`：页大小未知（`-1`），不因短页终止，只由空页/全重复兜底。
   *
   * 返回空列表、整页都是已存在的条目，两种情况无论 [pageSize] 多少都算到底
   * （服务端忽略 offset 时，再请求只会拿到同一批）。
   */
  fun append(
    pageItems: List<T>,
    pageSize: Int,
    key: (T) -> String,
  ): PagedList<T> {
    val known = items.mapTo(HashSet(items.size), key)
    val fresh = ArrayList<T>(pageItems.size)
    for (item in pageItems) {
      if (!known.add(key(item))) continue
      fresh += item
    }
    val nextPage = page + 1
    val end = pageItems.isEmpty() ||
      fresh.isEmpty() ||
      (pageSize > 0 && pageItems.size < pageSize) ||
      nextPage >= MAX_PAGES
    val merged = ArrayList<T>(items.size + fresh.size)
    merged.addAll(items)
    merged.addAll(fresh)
    return PagedList(items = merged, page = nextPage, endReached = end)
  }

  private companion object {
    /**
     * Hard stop for a source that never returns an empty or a repeated page.
     * Without it the probe mode (`pageSize <= 0`) would keep allocating and
     * requesting forever on a stream that always serves fresh books.
     */
    const val MAX_PAGES: Int = 200
  }
}
