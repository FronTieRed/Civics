# Town Hall and law lectern

Both are ordinary blocks that an admin points Civics at. Build them where players gather, for example a spawn building.

## Town Hall

Right-clicking the Town Hall block opens the Civics main menu, the same menu as `/civics`. On Bedrock, tapping or using the block does the same.

The block does nothing else while it is the Town Hall: a chest does not open and a bell does not ring. Choose something decorative, such as a bell or a lodestone.

**Set it:**

1. Stand within 5 blocks of the block and look at it.
2. Run `/civics admin set townhall`, or choose **Admin → Set Town Hall**.
3. The chat confirms the position, and the change goes into the public record (`/civics records admin`).

There is one Town Hall. Setting it again moves it. Breaking the block does no harm: right-clicks simply stop opening the menu until it is set again.

## Law lectern

The law lectern holds a written book, "Laws of the land":

- page 1 lists every law that is pending or in force;
- each law then starts on its own page.

Civics checks the book every second and rewrites it when:

- a law is enacted or repealed;
- a pending law comes into force;
- the lectern is moved;
- the book is missing.

Anyone can read the book. Nobody can take it.

**Set it:**

1. Place a lectern. Leave it empty; Civics puts the book in.
2. Stand within 5 blocks, look at the lectern, and run `/civics admin set lectern` (or **Admin → Set law lectern**).
   If the block you look at is not a lectern, the answer is "Look at a lectern first."
3. Within a second the book appears on the lectern.

**If the lectern is broken or replaced:**

- Civics logs one warning in the console, naming the position. It does not repeat the warning every second.
- It skips the lectern until a lectern stands there again; then it writes the book.
- To use another spot, set the lectern again.
- A lectern in an unloaded chunk is skipped quietly and filled when the chunk loads.

!!! note
    Breaking the law lectern drops its copy of the book, like any lectern. The copy is harmless (the menu and `/civics laws` show the same text), but protect the Town Hall build if you want only one copy around.

The same law book is in the menu (**Law book**) and in the commands `/civics laws` and `/civics law <number>`:

- Java players read it as a book;
- Bedrock players read it as a form.
