package voice.core.data.folders

import android.net.Uri
import android.provider.DocumentsContract

/**
 * The document uri a registered folder is scanned as, which is also its book id.
 *
 * The folder picker hands out a tree uri. A migrated entry already is a document
 * uri and keeps the exact uri the scanner used to use, so listening progress
 * survives the migration.
 */
public fun Uri.toRegisteredFolderDocumentUri(): Uri {
  if (pathSegments.contains("document")) return this
  return DocumentsContract.buildDocumentUriUsingTree(
    this,
    DocumentsContract.getTreeDocumentId(this),
  )
}

/**
 * The document a registration points at, whichever uri form it is stored in.
 *
 * The same folder can be addressed as a child document of a parent tree or as
 * the root of its own tree. Those uris differ, but this id is the same for both,
 * which is what makes a duplicate registration detectable.
 */
public fun Uri.folderDocumentId(): String = when {
  pathSegments.contains("document") -> DocumentsContract.getDocumentId(this)
  pathSegments.contains("tree") -> DocumentsContract.getTreeDocumentId(this)
  else -> DocumentsContract.getDocumentId(this)
}
